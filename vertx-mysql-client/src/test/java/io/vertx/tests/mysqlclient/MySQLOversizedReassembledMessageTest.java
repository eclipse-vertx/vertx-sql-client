/*
 * Copyright (c) 2011-2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */

package io.vertx.tests.mysqlclient;

import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.NetServer;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.MySQLConnection;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicReference;

import static io.vertx.mysqlclient.impl.protocol.CapabilitiesFlag.*;
import static io.vertx.mysqlclient.impl.protocol.Packets.OK_PACKET_HEADER;
import static io.vertx.mysqlclient.impl.protocol.Packets.ServerStatusFlags.SERVER_STATUS_AUTOCOMMIT;

@RunWith(VertxUnitRunner.class)
public class MySQLOversizedReassembledMessageTest {

  private static final int FULL_PACKET_PAYLOAD = 0xFFFFFF;
  private static final int MAX_ALLOWED_PACKET = 64 * 1024;
  private static final int AUTH_PLUGIN_DATA_PART1_LENGTH = 8;
  private static final int AUTH_PLUGIN_DATA_PART2_LENGTH = 12;
  private static final int AUTH_PLUGIN_DATA_LENGTH = AUTH_PLUGIN_DATA_PART1_LENGTH + AUTH_PLUGIN_DATA_PART2_LENGTH + 1;

  private Vertx vertx;

  @Before
  public void setUp() {
    vertx = Vertx.vertx();
  }

  @After
  public void tearDown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  @Test
  public void testUnsolicitedOversizedMessageClosesConnectionWithoutFailure(TestContext ctx) {
    Async async = ctx.async();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    vertx.exceptionHandler(failure::set);
    fakeServer(1, 3).onComplete(ctx.asyncAssertSuccess(server -> {
      MySQLConnection.connect(vertx, connectOptions(server)).onComplete(ctx.asyncAssertSuccess(conn -> {
        conn.exceptionHandler(failure::set);
        conn.closeHandler(v -> {
          Throwable reportedFailure = failure.get();
          server.close();
          if (reportedFailure != null) {
            ctx.fail(reportedFailure);
          } else {
            async.complete();
          }
        });
      }));
    }));
  }

  @Test
  public void testOversizedMessageWithCommandInFlightFailsCommand(TestContext ctx) {
    Async async = ctx.async(2);
    fakeServer(2, 1).onComplete(ctx.asyncAssertSuccess(server -> {
      MySQLConnection.connect(vertx, connectOptions(server)).onComplete(ctx.asyncAssertSuccess(conn -> {
        conn.closeHandler(v -> {
          server.close();
          async.countDown();
        });
        conn
          .query("SELECT 1")
          .execute()
          .onComplete(ctx.asyncAssertFailure(err -> {
            ctx.assertTrue(err.getMessage().contains("MySQL reassembled message size exceeds limit"),
              "Expected 'MySQL reassembled message size exceeds limit' error but got: " + err.getMessage());
            async.countDown();
          }));
      }));
    }));
  }

  private MySQLConnectOptions connectOptions(NetServer server) {
    return new MySQLConnectOptions()
      .setHost("localhost")
      .setPort(server.actualPort())
      .setMaxAllowedPacket(MAX_ALLOWED_PACKET);
  }

  private Future<NetServer> fakeServer(int floodAfterClientPackets, int floodSequenceId) {
    NetServer server = vertx.createNetServer();
    server.connectHandler(socket -> {
      socket.write(initialHandshakePacket());
      Buffer[] received = {Buffer.buffer()};
      int[] clientPackets = {0};
      socket.handler(buffer -> {
        received[0].appendBuffer(buffer);
        while (received[0].length() >= 4) {
          int payloadLength = payloadLength(received[0]);
          if (received[0].length() < 4 + payloadLength) {
            break;
          }
          received[0] = received[0].getBuffer(4 + payloadLength, received[0].length());
          clientPackets[0]++;
          if (clientPackets[0] == 1) {
            socket.write(okPacket());
          }
          if (clientPackets[0] == floodAfterClientPackets) {
            socket.write(oversizedPackets(floodSequenceId));
          }
        }
      });
    });
    return server.listen(0, "localhost");
  }

  private static int payloadLength(Buffer packet) {
    return (packet.getByte(0) & 0xFF) | ((packet.getByte(1) & 0xFF) << 8) | ((packet.getByte(2) & 0xFF) << 16);
  }

  private static Buffer frame(Buffer payload, int sequenceId) {
    int payloadLength = payload.length();
    return Buffer.buffer()
      .appendUnsignedByte((short) (payloadLength & 0xFF))
      .appendUnsignedByte((short) ((payloadLength >> 8) & 0xFF))
      .appendUnsignedByte((short) ((payloadLength >> 16) & 0xFF))
      .appendByte((byte) (sequenceId & 0xFF))
      .appendBuffer(payload);
  }

  private static Buffer initialHandshakePacket() {
    int serverCapabilities = CLIENT_PROTOCOL_41 | CLIENT_SECURE_CONNECTION | CLIENT_TRANSACTIONS | CLIENT_PLUGIN_AUTH;
    Buffer payload = Buffer.buffer()
      .appendByte((byte) 10)
      .appendString("8.0.32")
      .appendByte((byte) 0)
      .appendIntLE(1)
      .appendBytes(new byte[AUTH_PLUGIN_DATA_PART1_LENGTH])
      .appendByte((byte) 0)
      .appendUnsignedShortLE(serverCapabilities & 0xFFFF)
      .appendUnsignedByte((short) 45)
      .appendUnsignedShortLE(SERVER_STATUS_AUTOCOMMIT)
      .appendUnsignedShortLE(serverCapabilities >>> 16)
      .appendUnsignedByte((short) AUTH_PLUGIN_DATA_LENGTH)
      .appendBytes(new byte[10])
      .appendBytes(new byte[AUTH_PLUGIN_DATA_PART2_LENGTH])
      .appendByte((byte) 0)
      .appendString("mysql_native_password")
      .appendByte((byte) 0);
    return frame(payload, 0);
  }

  private static Buffer okPacket() {
    Buffer payload = Buffer.buffer()
      .appendByte((byte) OK_PACKET_HEADER)
      .appendByte((byte) 0)
      .appendByte((byte) 0)
      .appendUnsignedShortLE(SERVER_STATUS_AUTOCOMMIT)
      .appendUnsignedShortLE(0);
    return frame(payload, 2);
  }

  private static Buffer oversizedPackets(int sequenceId) {
    int continuationPayloadLength = 100;
    return Buffer.buffer()
      .appendUnsignedByte((short) (FULL_PACKET_PAYLOAD & 0xFF))
      .appendUnsignedByte((short) ((FULL_PACKET_PAYLOAD >> 8) & 0xFF))
      .appendUnsignedByte((short) ((FULL_PACKET_PAYLOAD >> 16) & 0xFF))
      .appendByte((byte) (sequenceId & 0xFF))
      .appendBytes(new byte[FULL_PACKET_PAYLOAD])
      .appendUnsignedByte((short) (continuationPayloadLength & 0xFF))
      .appendUnsignedByte((short) ((continuationPayloadLength >> 8) & 0xFF))
      .appendUnsignedByte((short) ((continuationPayloadLength >> 16) & 0xFF))
      .appendByte((byte) ((sequenceId + 1) & 0xFF))
      .appendBytes(new byte[continuationPayloadLength]);
  }
}

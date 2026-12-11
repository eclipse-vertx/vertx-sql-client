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

package io.vertx.tests.pgclient;

import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.PgConnection;
import io.vertx.pgclient.SslMode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;

/**
 * User defined types get their OID from the server, so a fake server is used to return a given one.
 */
@RunWith(VertxUnitRunner.class)
public class PgHstoreOidCollisionTest {

  private Vertx vertx;

  @Before
  public void setup() {
    vertx = Vertx.vertx();
  }

  @After
  public void tearDown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  @Test
  public void testDecodeUserDefinedTypeWithOid33670(TestContext ctx) {
    vertx.createNetServer().connectHandler(socket -> {
      Buffer[] received = {Buffer.buffer()};
      boolean[] started = new boolean[1];
      socket.handler(data -> {
        if (!started[0]) {
          started[0] = true;
          socket.write(message('R', Buffer.buffer().appendInt(0))
            .appendBuffer(message('S', cString("client_encoding").appendBuffer(cString("UTF8"))))
            .appendBuffer(readyForQuery()));
          return;
        }
        Buffer pending = received[0].appendBuffer(data);
        int pos = 0;
        while (pending.length() - pos >= 5 && pending.length() - pos > pending.getInt(pos + 1)) {
          switch (pending.getByte(pos)) {
            case 'P':
              socket.write(message('1', Buffer.buffer()));
              break;
            case 'D':
              socket.write(message('t', Buffer.buffer().appendShort((short) 0)));
              socket.write(rowDescription(33670));
              break;
            case 'B':
              socket.write(message('2', Buffer.buffer()));
              break;
            case 'E':
              // An enum value has the same representation in text and binary format
              socket.write(message('D', Buffer.buffer().appendShort((short) 1).appendInt(5).appendString("happy")));
              socket.write(message('C', cString("SELECT 1")));
              break;
            case 'S':
              socket.write(readyForQuery());
              break;
          }
          pos += 1 + pending.getInt(pos + 1);
        }
        received[0] = pending.getBuffer(pos, pending.length());
      });
    }).listen(0, "localhost")
      .compose(server -> PgConnection.connect(vertx, new PgConnectOptions()
        .setHost("localhost")
        .setPort(server.actualPort())
        .setUser("test")
        .setPassword("test")
        .setDatabase("test")
        .setSslMode(SslMode.DISABLE)))
      .compose(conn -> conn.preparedQuery("SELECT mood FROM person").execute())
      .onComplete(ctx.asyncAssertSuccess(rows -> ctx.assertEquals("happy", rows.iterator().next().getString("mood"))));
  }

  private static Buffer message(char type, Buffer body) {
    return Buffer.buffer().appendByte((byte) type).appendInt(4 + body.length()).appendBuffer(body);
  }

  private static Buffer readyForQuery() {
    return message('Z', Buffer.buffer().appendByte((byte) 'I'));
  }

  private static Buffer cString(String value) {
    return Buffer.buffer(value.getBytes(StandardCharsets.UTF_8)).appendByte((byte) 0);
  }

  private static Buffer rowDescription(int typeOid) {
    return message('T', Buffer.buffer()
      .appendShort((short) 1)
      .appendBuffer(cString("mood"))
      .appendInt(0)
      .appendShort((short) 0)
      .appendInt(typeOid)
      .appendShort((short) 4)
      .appendInt(-1)
      .appendShort((short) 0));
  }
}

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
import io.vertx.core.net.NetSocket;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.MySQLConnection;
import io.vertx.sqlclient.Cursor;
import io.vertx.sqlclient.Tuple;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A server can reject an execution before reading the parameter types it carries: Galera does, when the transaction
 * lost a conflict with one committed on another node. The types must then be sent again, or the server fails the next
 * execution (error 1210), or reads its values with the types of a previous one.
 * <p>
 * The server is a fake one: it remembers the types of the executions it accepts, as a real server does.
 */
@RunWith(VertxUnitRunner.class)
public class MySQLRejectedExecuteTest {

  private static final String SQL = "UPDATE t SET a = ? WHERE id = ?";

  private static final String LONGS = "08,08";
  private static final String DOUBLE_LONG = "05,08";
  private static final String NONE = null;

  private Vertx vertx;
  private NetServer server;

  // The executions to reject, from 1
  private final Set<Integer> rejected = Collections.synchronizedSet(new HashSet<>());
  // For each execution, the types it carried, or null
  private final List<String> sentTypes = Collections.synchronizedList(new ArrayList<>());
  // For each accepted execution, the types the server read its values with
  private final List<String> usedTypes = Collections.synchronizedList(new ArrayList<>());

  @Before
  public void setup(TestContext ctx) {
    vertx = Vertx.vertx();
    server = vertx.createNetServer().connectHandler(socket -> new FakeSession(socket).start());
    server.listen(0, "localhost").onComplete(ctx.asyncAssertSuccess());
  }

  @After
  public void teardown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  private Future<MySQLConnection> connect(int pipeliningLimit) {
    return MySQLConnection.connect(vertx, new MySQLConnectOptions()
      .setHost("localhost")
      .setPort(server.actualPort())
      .setUser("user")
      .setPassword("")
      .setCachePreparedStatements(true)
      .setPipeliningLimit(pipeliningLimit));
  }

  private static Future<Boolean> update(MySQLConnection conn, Object value) {
    return conn.preparedQuery(SQL).execute(Tuple.of(value, 1L)).map(true).otherwise(false);
  }

  @Test
  public void testTypesOmittedOnceAccepted(TestContext ctx) {
    connect(1)
      .compose(conn -> update(conn, 1L).compose(v -> update(conn, 2L)).compose(v -> update(conn, 3L)))
      .onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(Arrays.asList(LONGS, NONE, NONE), sentTypes);
        ctx.assertEquals(Arrays.asList(LONGS, LONGS, LONGS), usedTypes);
      }));
  }

  @Test
  public void testFirstExecuteRejected(TestContext ctx) {
    rejected.add(1);
    connect(1)
      .compose(conn -> update(conn, 1L).compose(v -> update(conn, 1L)).compose(v -> update(conn, 1L)))
      .onComplete(ctx.asyncAssertSuccess(succeeded -> {
        ctx.assertTrue(succeeded);
        ctx.assertEquals(Arrays.asList(LONGS, LONGS, NONE), sentTypes);
        ctx.assertEquals(Arrays.asList(LONGS, LONGS), usedTypes);
      }));
  }

  @Test
  public void testExecuteWithOtherTypesRejected(TestContext ctx) {
    rejected.add(2);
    connect(1)
      .compose(conn -> update(conn, 7L).compose(v -> update(conn, 2.5D)).compose(v -> update(conn, 2.5D)))
      .onComplete(ctx.asyncAssertSuccess(succeeded -> {
        ctx.assertTrue(succeeded);
        ctx.assertEquals(Arrays.asList(LONGS, DOUBLE_LONG, DOUBLE_LONG), sentTypes);
        ctx.assertEquals(Arrays.asList(LONGS, DOUBLE_LONG), usedTypes);
      }));
  }

  @Test
  public void testExplicitlyPreparedStatement(TestContext ctx) {
    rejected.add(2);
    connect(1)
      .compose(conn -> conn.prepare(SQL))
      .compose(ps -> ps.query().execute(Tuple.of(7L, 1L))
        .compose(v -> ps.query().execute(Tuple.of(2.5D, 1L)).map(true).otherwise(false))
        .compose(v -> ps.query().execute(Tuple.of(2.5D, 1L))))
      .onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(Arrays.asList(LONGS, DOUBLE_LONG), usedTypes);
      }));
  }

  @Test
  public void testPipelinedExecutes(TestContext ctx) {
    // The executions after the rejected one are sent before its response is received
    rejected.add(2);
    connect(8)
      .compose(conn -> update(conn, 7L).compose(v -> Future.join(update(conn, 2.5D), update(conn, 3.5D), update(conn, 4.5D)))
        .compose(v -> update(conn, 5.5D)))
      .onComplete(ctx.asyncAssertSuccess(succeeded -> {
        ctx.assertTrue(succeeded);
        ctx.assertEquals(Arrays.asList(LONGS, DOUBLE_LONG, DOUBLE_LONG, DOUBLE_LONG), usedTypes);
        ctx.assertEquals(NONE, sentTypes.get(4));
      }));
  }

  @Test
  public void testPipelinedExecutesWithAlternatingTypes(TestContext ctx) {
    // The first response is about types that were replaced since
    rejected.add(2);
    connect(8)
      .compose(conn -> Future.join(update(conn, 7L), update(conn, 2.5D)).compose(v -> update(conn, 2.5D)))
      .onComplete(ctx.asyncAssertSuccess(succeeded -> {
        ctx.assertTrue(succeeded);
        ctx.assertEquals(Arrays.asList(LONGS, DOUBLE_LONG), usedTypes);
      }));
  }

  @Test
  public void testBatch(TestContext ctx) {
    testBatch(ctx, 1);
  }

  @Test
  public void testPipelinedBatch(TestContext ctx) {
    testBatch(ctx, 8);
  }

  private void testBatch(TestContext ctx, int pipeliningLimit) {
    rejected.add(2);
    List<Tuple> batch = Arrays.asList(Tuple.of(2.5D, 1L), Tuple.of(3.5D, 1L), Tuple.of(4.5D, 1L));
    connect(pipeliningLimit)
      .compose(conn -> update(conn, 7L)
        .compose(v -> conn.preparedQuery(SQL).executeBatch(batch).map(true).otherwise(false))
        .compose(succeeded -> {
          ctx.assertFalse(succeeded);
          return update(conn, 5.5D);
        }))
      .onComplete(ctx.asyncAssertSuccess(succeeded -> {
        ctx.assertTrue(succeeded);
        ctx.assertEquals(Arrays.asList(LONGS, DOUBLE_LONG, DOUBLE_LONG, DOUBLE_LONG), usedTypes);
      }));
  }

  @Test
  public void testLastOfPipelinedBatchRejected(TestContext ctx) {
    rejected.add(3);
    List<Tuple> batch = Arrays.asList(Tuple.of(7L, 1L), Tuple.of(8L, 1L), Tuple.of(2.5D, 1L));
    connect(8)
      .compose(conn -> conn.preparedQuery(SQL).executeBatch(batch).map(true).otherwise(false)
        .compose(v -> update(conn, 2.5D)))
      .onComplete(ctx.asyncAssertSuccess(succeeded -> {
        ctx.assertTrue(succeeded);
        ctx.assertEquals(Arrays.asList(LONGS, LONGS, DOUBLE_LONG), usedTypes);
      }));
  }

  @Test
  public void testCursorRejected(TestContext ctx) {
    rejected.add(1);
    connect(1)
      .compose(conn -> conn.prepare(SQL))
      .compose(ps -> {
        Cursor cursor = ps.cursor(Tuple.of(2.5D, 1L));
        return cursor.read(10).map(true).otherwise(false)
          .compose(succeeded -> {
            ctx.assertFalse(succeeded);
            return ps.query().execute(Tuple.of(2.5D, 1L));
          });
      })
      .onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(Arrays.asList(DOUBLE_LONG), usedTypes);
      }));
  }

  /**
   * Prepares any statement, with two parameters, and answers its executions with an OK packet, or an error if
   * {@link #rejected}, without reading the types then.
   */
  private class FakeSession {

    private final NetSocket socket;
    private Buffer received = Buffer.buffer();
    private boolean authenticated;
    private String knownTypes;

    FakeSession(NetSocket socket) {
      this.socket = socket;
    }

    void start() {
      socket.handler(buffer -> {
        received.appendBuffer(buffer);
        while (received.length() >= 4 && received.length() >= 4 + received.getMediumLE(0)) {
          int end = 4 + received.getMediumLE(0);
          Buffer payload = received.getBuffer(4, end);
          received = received.getBuffer(end, received.length());
          handle(payload);
        }
      });
      send(0, Buffer.buffer()
        .appendByte((byte) 10)
        .appendString("8.0.0").appendByte((byte) 0)
        .appendIntLE(1)
        .appendString("abcdefgh").appendByte((byte) 0)
        .appendUnsignedShortLE(0xA209) // capabilities, lower part
        .appendByte((byte) 33)
        .appendUnsignedShortLE(2)
        .appendUnsignedShortLE(0x0008) // capabilities, upper part
        .appendByte((byte) 21)
        .appendBytes(new byte[10])
        .appendString("abcdefghijkl").appendByte((byte) 0)
        .appendString("mysql_native_password").appendByte((byte) 0));
    }

    private void handle(Buffer payload) {
      if (!authenticated) {
        authenticated = true;
        sendOk(2);
        return;
      }
      switch (payload.getByte(0)) {
        case 0x01: // COM_QUIT
          socket.close();
          break;
        case 0x16: // COM_STMT_PREPARE
          knownTypes = null;
          send(1, Buffer.buffer().appendByte((byte) 0).appendIntLE(1).appendUnsignedShortLE(0).appendUnsignedShortLE(2)
            .appendByte((byte) 0).appendUnsignedShortLE(0));
          sendParameterDefinition(2);
          sendParameterDefinition(3);
          send(4, Buffer.buffer().appendByte((byte) 0xFE).appendUnsignedShortLE(0).appendUnsignedShortLE(2));
          break;
        case 0x17: // COM_STMT_EXECUTE
          // header, statement id, flags, iteration count, null bitmap, then whether there are types
          String types = payload.getByte(11) == 1
            ? String.format("%02x,%02x", payload.getUnsignedByte(12), payload.getUnsignedByte(14)) : null;
          sentTypes.add(types);
          if (rejected.contains(sentTypes.size())) {
            sendError(1213, "40001", "Deadlock found when trying to get lock");
            break;
          }
          if (types != null) {
            knownTypes = types;
          }
          if (knownTypes == null) {
            sendError(1210, "HY000", "Incorrect arguments to mysqld_stmt_execute");
          } else {
            usedTypes.add(knownTypes);
            sendOk(1);
          }
          break;
        case 0x19: // COM_STMT_CLOSE has no response
          break;
        default:
          sendOk(1);
      }
    }

    private void sendParameterDefinition(int sequenceId) {
      send(sequenceId, Buffer.buffer()
        .appendByte((byte) 3).appendString("def")
        .appendBytes(new byte[3]) // schema, table, original table
        .appendByte((byte) 1).appendString("?")
        .appendByte((byte) 0) // original name
        .appendByte((byte) 12)
        .appendUnsignedShortLE(63)
        .appendIntLE(0)
        .appendByte((byte) 0xFD)
        .appendUnsignedShortLE(0)
        .appendBytes(new byte[3]));
    }

    private void sendOk(int sequenceId) {
      send(sequenceId, Buffer.buffer().appendBytes(new byte[]{0, 0, 0, 2, 0, 0, 0}));
    }

    private void sendError(int code, String sqlState, String message) {
      send(1, Buffer.buffer().appendByte((byte) 0xFF).appendUnsignedShortLE(code)
        .appendString("#").appendString(sqlState).appendString(message));
    }

    private void send(int sequenceId, Buffer payload) {
      socket.write(Buffer.buffer().appendMediumLE(payload.length()).appendByte((byte) sequenceId).appendBuffer(payload));
    }
  }
}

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

package io.vertx.tests.pgclient.tck;

import io.vertx.core.Future;
import io.vertx.core.buffer.Buffer;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.PgConnection;
import io.vertx.pgclient.PgException;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.RowSet;
import io.vertx.sqlclient.Tuple;
import io.vertx.sqlclient.data.BitVector;
import io.vertx.sqlclient.data.FloatVector;
import io.vertx.sqlclient.data.HalfFloatVector;
import io.vertx.sqlclient.data.SparseFloatVector;
import io.vertx.tests.pgclient.junit.ContainerPgRule;
import io.vertx.tests.pgclient.junit.ContainerPgVectorRule;
import io.vertx.tests.sqlclient.ProxyServer;
import io.vertx.tests.sqlclient.tck.VectorDataTypeTestBase;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(VertxUnitRunner.class)
public class PgVectorDataTypeTest extends VectorDataTypeTestBase {

  @ClassRule
  public static final ContainerPgVectorRule rule = ContainerPgVectorRule.SHARED_INSTANCE;

  // A database without the pgvector extension
  @ClassRule
  public static final ContainerPgRule plainRule = ContainerPgRule.SHARED_INSTANCE;

  private static final int INSERTED_ROW_ID = 100;

  @Override
  protected void initConnector() {
    connector = ClientConfig.CONNECT.connect(vertx, rule.options());
  }

  @Override
  protected String statement(String... parts) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < parts.length; i++) {
      if (i > 0) {
        sb.append("$").append(i);
      }
      sb.append(parts[i]);
    }
    return sb.toString();
  }

  private static void assertHalfVector(TestContext ctx, Object value, float[] expected) {
    ctx.assertTrue(value instanceof HalfFloatVector, "Expected HalfFloatVector but was: " + value);
    float[] actual = ((HalfFloatVector) value).toFloatArray();
    ctx.assertEquals(expected.length, actual.length);
    for (int i = 0; i < expected.length; i++) {
      ctx.assertInRange(expected[i], actual[i], 1e-3);
    }
  }

  @Test
  public void testDecodeHalfVec(TestContext ctx) {
    String sql = "SELECT emb FROM vertx_test_halfvec WHERE id = 1";
    connector.connect(ctx.asyncAssertSuccess(conn -> {
      // text protocol
      conn.query(sql).execute().onComplete(ctx.asyncAssertSuccess(textResult -> {
        ctx.assertEquals(1, textResult.size());
        assertHalfVector(ctx, textResult.iterator().next().getValue(0), new float[]{0.1f, 0.2f, 0.3f});
        // binary protocol
        conn.preparedQuery(sql).execute().onComplete(ctx.asyncAssertSuccess(binaryResult -> {
          ctx.assertEquals(1, binaryResult.size());
          assertHalfVector(ctx, binaryResult.iterator().next().getValue(0), new float[]{0.1f, 0.2f, 0.3f});
          conn.close();
        }));
      }));
    }));
  }

  @Test
  public void testEncodeHalfVec(TestContext ctx) {
    float[] inserted = {0.25f, -0.5f, 3.0f};
    connector.connect(ctx.asyncAssertSuccess(conn -> {
      conn.preparedQuery(statement("INSERT INTO vertx_test_halfvec (id, emb) VALUES (", ", ", ")"))
        .execute(Tuple.of(INSERTED_ROW_ID, HalfFloatVector.create(inserted)))
        .onComplete(ctx.asyncAssertSuccess(insertResult -> {
          ctx.assertEquals(1, insertResult.rowCount());
          conn.preparedQuery("SELECT emb FROM vertx_test_halfvec WHERE id = " + INSERTED_ROW_ID)
            .execute()
            .onComplete(ctx.asyncAssertSuccess(result -> {
              ctx.assertEquals(1, result.size());
              // The values are exactly representable in half precision
              ctx.assertEquals(HalfFloatVector.create(inserted), result.iterator().next().getValue(0));
              conn.preparedQuery("DELETE FROM vertx_test_halfvec WHERE id = " + INSERTED_ROW_ID)
                .execute()
                .onComplete(ctx.asyncAssertSuccess(deleteResult -> conn.close()));
            }));
        }));
    }));
  }

  @Test
  public void testDecodeSparseVec(TestContext ctx) {
    String sql = "SELECT emb FROM vertx_test_sparsevec WHERE id = 1";
    SparseFloatVector expected = SparseFloatVector.create(10, new int[]{0, 4}, new float[]{0.5f, -0.25f});
    connector.connect(ctx.asyncAssertSuccess(conn -> {
      // text protocol
      conn.query(sql).execute().onComplete(ctx.asyncAssertSuccess(textResult -> {
        ctx.assertEquals(1, textResult.size());
        ctx.assertEquals(expected, textResult.iterator().next().getValue(0));
        // binary protocol
        conn.preparedQuery(sql).execute().onComplete(ctx.asyncAssertSuccess(binaryResult -> {
          ctx.assertEquals(1, binaryResult.size());
          ctx.assertEquals(expected, binaryResult.iterator().next().getValue(0));
          conn.close();
        }));
      }));
    }));
  }

  @Test
  public void testEncodeSparseVec(TestContext ctx) {
    SparseFloatVector inserted = SparseFloatVector.create(10, new int[]{1, 9}, new float[]{1.5f, 2.0f});
    connector.connect(ctx.asyncAssertSuccess(conn -> {
      conn.preparedQuery(statement("INSERT INTO vertx_test_sparsevec (id, emb) VALUES (", ", ", ")"))
        .execute(Tuple.of(INSERTED_ROW_ID, inserted))
        .onComplete(ctx.asyncAssertSuccess(insertResult -> {
          ctx.assertEquals(1, insertResult.rowCount());
          conn.preparedQuery("SELECT emb FROM vertx_test_sparsevec WHERE id = " + INSERTED_ROW_ID)
            .execute()
            .onComplete(ctx.asyncAssertSuccess(result -> {
              ctx.assertEquals(1, result.size());
              ctx.assertEquals(inserted, result.iterator().next().getValue(0));
              conn.preparedQuery("DELETE FROM vertx_test_sparsevec WHERE id = " + INSERTED_ROW_ID)
                .execute()
                .onComplete(ctx.asyncAssertSuccess(deleteResult -> conn.close()));
            }));
        }));
    }));
  }

  @Test
  public void testDecodeBitVec(TestContext ctx) {
    String sql = "SELECT emb FROM vertx_test_bitvec WHERE id = 1";
    BitVector expected = BitVector.create("10110100");
    connector.connect(ctx.asyncAssertSuccess(conn -> {
      // text protocol
      conn.query(sql).execute().onComplete(ctx.asyncAssertSuccess(textResult -> {
        ctx.assertEquals(1, textResult.size());
        Row textRow = textResult.iterator().next();
        ctx.assertEquals("10110100", textRow.getValue(0));
        ctx.assertEquals(expected, textRow.get(BitVector.class, 0));
        // binary protocol
        conn.preparedQuery(sql).execute().onComplete(ctx.asyncAssertSuccess(binaryResult -> {
          ctx.assertEquals(1, binaryResult.size());
          Row binaryRow = binaryResult.iterator().next();
          ctx.assertTrue(binaryRow.getValue(0) instanceof Buffer, "Expected Buffer but was: " + binaryRow.getValue(0));
          ctx.assertEquals(expected, binaryRow.get(BitVector.class, 0));
          conn.close();
        }));
      }));
    }));
  }

  @Test
  public void testExplicitParamTypesFallback(TestContext ctx) {
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    connector.connect(ctx.asyncAssertSuccess(conn -> {
      // The server cannot infer the type of the parameter, the statement is prepared again with the types of the tuple
      conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector)).onComplete(ctx.asyncAssertSuccess(result -> {
        ctx.assertEquals(1, result.size());
        ctx.assertEquals(false, result.iterator().next().getValue(0));
        conn.close();
      }));
    }));
  }

  private static void assertMessage(TestContext ctx, Throwable err, String fragment) {
    ctx.assertTrue(err.getMessage().contains(fragment), "Unexpected message: " + err.getMessage());
  }

  // The server cannot determine the type of the parameter: SQLSTATE 42P18 indeterminate_datatype
  private static void assertIndeterminateParameterType(TestContext ctx, Throwable err) {
    ctx.assertTrue(err instanceof PgException, "Unexpected failure: " + err);
    ctx.assertEquals("42P18", ((PgException) err).getSqlState());
  }

  @Test
  public void testVectorParamOptionDisabledServerInferredType(TestContext ctx) {
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    PgConnection.connect(vertx, rule.options().setVectorTypeEnabled(false)).onComplete(ctx.asyncAssertSuccess(conn -> {
      // The server infers the vector type of the parameter, the type is not known by the connection
      conn.preparedQuery(statement("INSERT INTO vertx_test_vector (id, emb, notes) VALUES (", ", ", ", ", ")"))
        .execute(Tuple.of(INSERTED_ROW_ID, vector, "disabled"))
        .onComplete(ctx.asyncAssertFailure(err -> {
          assertMessage(ctx, err, "can not be coerced");
          conn.close();
        }));
    }));
  }

  @Test
  public void testVectorParamOptionDisabledIndeterminateType(TestContext ctx) {
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    PgConnection.connect(vertx, rule.options().setVectorTypeEnabled(false)).onComplete(ctx.asyncAssertSuccess(conn -> {
      // The server cannot infer the type of the parameter, the statement is prepared again with the types of the tuple
      conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector)).onComplete(ctx.asyncAssertFailure(err -> {
        assertIndeterminateParameterType(ctx, err);
        conn.close();
      }));
    }));
  }

  @Test
  public void testVectorParamOptionEnabledExtensionMissing(TestContext ctx) {
    // The pgvector types are not found in a database without the extension: the connection works, vectors are unavailable
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    HalfFloatVector halfVector = HalfFloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    PgConnection.connect(vertx, plainRule.options().setVectorTypeEnabled(true)).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector)).onComplete(ctx.asyncAssertFailure(err1 -> {
        assertIndeterminateParameterType(ctx, err1);
        conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(halfVector)).onComplete(ctx.asyncAssertFailure(err2 -> {
          assertIndeterminateParameterType(ctx, err2);
          conn.close();
        }));
      }));
    }));
  }

  @Test
  public void testConnectionUsableAfterVectorParamFailure(TestContext ctx) {
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    Async async = ctx.async();
    PgConnection.connect(vertx, rule.options().setVectorTypeEnabled(false)).onComplete(ctx.asyncAssertSuccess(conn -> {
      // Pipelined commands around the failing one
      Future<RowSet<Row>> before = conn.query("SELECT 1 AS v FROM pg_sleep(0.2)").execute();
      Future<RowSet<Row>> failing = conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector));
      Future<RowSet<Row>> after1 = conn.query("SELECT 2 AS v").execute();
      Future<RowSet<Row>> after2 = conn.preparedQuery("SELECT $1::int4 AS v").execute(Tuple.of(3));
      Future.join(before, failing, after1, after2).onComplete(ar -> {
        ctx.assertTrue(failing.failed());
        assertIndeterminateParameterType(ctx, failing.cause());
        ctx.assertEquals(1, before.result().iterator().next().getInteger("v"));
        ctx.assertEquals(2, after1.result().iterator().next().getInteger("v"));
        ctx.assertEquals(3, after2.result().iterator().next().getInteger("v"));
        // The connection is still usable
        conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector)).onComplete(ctx.asyncAssertFailure(err -> {
          conn.preparedQuery("SELECT $1::int4 AS v").execute(Tuple.of(4)).onComplete(ctx.asyncAssertSuccess(rows -> {
            ctx.assertEquals(4, rows.iterator().next().getInteger("v"));
            conn.close();
            async.complete();
          }));
        }));
      });
    }));
  }

  @Test
  public void testConnectionUsableAfterVectorParamFailureWithPreparedStatementCache(TestContext ctx) {
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    Async async = ctx.async();
    PgConnection.connect(vertx, rule.options().setVectorTypeEnabled(false).setCachePreparedStatements(true)).onComplete(ctx.asyncAssertSuccess(conn -> {
      Future<RowSet<Row>> failing1 = conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector));
      Future<RowSet<Row>> success1 = conn.preparedQuery("SELECT $1::int4 AS v").execute(Tuple.of(1));
      Future<RowSet<Row>> failing2 = conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector));
      Future<RowSet<Row>> success2 = conn.preparedQuery("SELECT $1::int4 AS v").execute(Tuple.of(2));
      Future.join(failing1, success1, failing2, success2).onComplete(ar -> {
        ctx.assertTrue(failing1.failed());
        ctx.assertTrue(failing2.failed());
        ctx.assertEquals(1, success1.result().iterator().next().getInteger("v"));
        ctx.assertEquals(2, success2.result().iterator().next().getInteger("v"));
        conn.close();
        async.complete();
      });
    }));
  }

  @Test
  public void testVectorOidDiscoveryFailureClosesConnection(TestContext ctx) {
    Async async = ctx.async(2);
    PgConnectOptions options = rule.options();
    ProxyServer proxy = ProxyServer.create(vertx, options.getPort(), options.getHost());
    proxy.proxyHandler(conn -> {
      conn.clientHandler(buff -> {
        if (buff.toString().contains("pg_extension")) {
          // Fail the discovery of the vector OIDs: ErrorResponse then ReadyForQuery
          Buffer response = Buffer.buffer()
            .appendByte((byte) 'E').appendInt(25)
            .appendByte((byte) 'S').appendString("ERROR").appendByte((byte) 0)
            .appendByte((byte) 'C').appendString("XX000").appendByte((byte) 0)
            .appendByte((byte) 'M').appendString("boom").appendByte((byte) 0)
            .appendByte((byte) 0)
            .appendByte((byte) 'Z').appendInt(5).appendByte((byte) 'I');
          conn.clientSocket().write(response);
        } else {
          conn.serverSocket().write(buff);
        }
      });
      // The client must close the connection that cannot be used
      conn.clientCloseHandler(v -> async.countDown());
      conn.connect();
    });
    proxy.listen(18951, "localhost", ctx.asyncAssertSuccess(v -> {
      PgConnection.connect(vertx, options.setHost("localhost").setPort(18951)).onComplete(ctx.asyncAssertFailure(err -> {
        assertMessage(ctx, err, "boom");
        async.countDown();
      }));
    }));
  }

  @Test
  public void testTypesOutsideTheExtensionAreIgnored(TestContext ctx) {
    // A type named vector that is not a member of the pgvector extension must not be picked up
    FloatVector vector = FloatVector.create(new float[]{0.5f, 1.5f, -2.5f});
    Async async = ctx.async();
    PgConnection.connect(vertx, plainRule.options()).compose(setup -> setup
      .query("CREATE SCHEMA vertx_fake_pgvector").execute()
      .compose(r -> setup.query("CREATE TYPE vertx_fake_pgvector.vector AS (a int4)").execute())
      .compose(r -> PgConnection.connect(vertx, plainRule.options().setVectorTypeEnabled(true)))
      .compose(conn -> conn.preparedQuery("SELECT $1 IS NULL").execute(Tuple.of(vector))
        .transform(ar -> {
          ctx.assertTrue(ar.failed());
          assertIndeterminateParameterType(ctx, ar.cause());
          return conn.close();
        }))
      .eventually(() -> setup.query("DROP SCHEMA vertx_fake_pgvector CASCADE").execute().compose(r -> setup.close()))
    ).onComplete(ctx.asyncAssertSuccess(v -> async.complete()));
  }
}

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

package io.vertx.tests.sqlclient.tck;

import io.vertx.core.Handler;
import io.vertx.core.Vertx;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.sqlclient.SqlConnectOptions;
import io.vertx.sqlclient.SqlConnection;
import io.vertx.tests.sqlclient.ProxyServer;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Verifies that commands complete when the connection to the database is lost.
 */
@RunWith(VertxUnitRunner.class)
public abstract class ConnectionLossTestBase {

  protected Vertx vertx;
  protected Connector<SqlConnection> connectionConnector;
  protected Connector<SqlConnection> poolConnector;

  protected SqlConnectOptions options;

  private final AtomicBoolean loseNextCommand = new AtomicBoolean();

  @Before
  public void setUp() throws Exception {
    vertx = Vertx.vertx();
    loseNextCommand.set(false);
  }

  @After
  public void tearDown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }


  protected abstract void initialConnector(int proxyPort);


  protected boolean supportsPipelining() {
    return false;
  }

  protected String selectOneSql() {
    return "SELECT 1";
  }

  protected void assertConnectionLostCause(TestContext ctx, Throwable cause) {
    ctx.assertNotNull(cause);
  }

  private void startProxy(TestContext ctx, Handler<Void> handler) {
    ProxyServer proxy = ProxyServer.create(vertx, options.getPort(), options.getHost());
    proxy.proxyHandler(conn -> {
      AtomicBoolean lost = new AtomicBoolean();
      conn.clientHandler(buff -> {
        if (lost.get() || loseNextCommand.compareAndSet(true, false)) {
          lost.set(true);
          conn.close();
        } else {
          conn.serverSocket().write(buff);
        }
      });
      conn.connect();
    });
    proxy.listen(0, "localhost", ctx.asyncAssertSuccess(v -> {
      initialConnector(proxy.actualPort());
      handler.handle(null);
    }));
  }

  @Test
  public void testInflightCommandFailsOnConnectionLoss(TestContext ctx) {
    startProxy(ctx, v -> {
      connectionConnector.connect(ctx.asyncAssertSuccess(conn -> {
        loseNextCommand.set(true);
        conn.query(selectOneSql()).execute().onComplete(ctx.asyncAssertFailure(err -> {
          assertConnectionLostCause(ctx, err);
        }));
      }));
    });
  }

  @Test
  public void testRollbackFromFailureHandlerCompletes(TestContext ctx) {
    testRollbackFromFailureHandlerCompletes(ctx, false);
  }

  @Test
  public void testRollbackFromFailureHandlerCompletesWithPool(TestContext ctx) {
    testRollbackFromFailureHandlerCompletes(ctx, true);
  }

  private void testRollbackFromFailureHandlerCompletes(TestContext ctx, boolean pooled) {
    startProxy(ctx, v -> {
      // The connectors are only created once the proxy is started
      Connector<SqlConnection> connector = pooled ? poolConnector : connectionConnector;
      connector.connect(ctx.asyncAssertSuccess(conn -> {
        conn.begin().onComplete(ctx.asyncAssertSuccess(tx -> {
          loseNextCommand.set(true);
          conn.query(selectOneSql()).execute().onComplete(ctx.asyncAssertFailure(queryErr -> {
            assertConnectionLostCause(ctx, queryErr);
            // Must complete, not hang
            tx.rollback().onComplete(ctx.asyncAssertFailure());
          }));
        }));
      }));
    });
  }

  @Test
  public void testPoolWaitersGetNewConnectionAfterLoss(TestContext ctx) {
    int waiters = 3;
    Async async = ctx.async(waiters);
    startProxy(ctx, v -> {
      poolConnector.connect(ctx.asyncAssertSuccess(first -> {
        for (int i = 0; i < waiters; i++) {
          poolConnector.connect(ctx.asyncAssertSuccess(conn -> {
            conn.query(selectOneSql()).execute().onComplete(ctx.asyncAssertSuccess(rows -> {
              ctx.assertEquals(1, rows.size());
              conn.close().onComplete(ctx.asyncAssertSuccess(c -> async.countDown()));
            }));
          }));
        }
        loseNextCommand.set(true);
        first.query(selectOneSql()).execute().onComplete(ctx.asyncAssertFailure(err -> {
          assertConnectionLostCause(ctx, err);
        }));
      }));
    });
  }

  @Test
  public void testPipelinedCommandsFailOnConnectionLoss(TestContext ctx) {
    Assume.assumeTrue("Pipelining is not supported", supportsPipelining());
    int num = 8;
    Async async = ctx.async(num);
    startProxy(ctx, v -> {
      connectionConnector.connect(ctx.asyncAssertSuccess(conn -> {
        loseNextCommand.set(true);
        for (int i = 0; i < num; i++) {
          conn.query(selectOneSql()).execute().onComplete(ctx.asyncAssertFailure(err -> {
            assertConnectionLostCause(ctx, err);
            async.countDown();
          }));
        }
      }));
    });
  }
}

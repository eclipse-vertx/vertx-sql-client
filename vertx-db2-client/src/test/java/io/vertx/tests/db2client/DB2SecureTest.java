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

package io.vertx.tests.db2client;

import io.vertx.core.net.ClientSSLOptions;
import io.vertx.db2client.DB2ConnectOptions;
import io.vertx.db2client.DB2Connection;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.tests.db2client.junit.DB2Resource;
import io.vertx.tests.db2client.tck.ClientConfig;
import io.vertx.tests.sqlclient.tck.SimpleQueryTestBase;
import org.junit.Before;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TestName;
import org.junit.runner.RunWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLException;

@RunWith(VertxUnitRunner.class)
public class DB2SecureTest extends SimpleQueryTestBase {

  private static final Logger logger = LoggerFactory.getLogger(DB2SecureTest.class);

  @ClassRule
    public static DB2Resource rule = DB2Resource.SHARED_INSTANCE;

  @Rule
  public TestName testName = new TestName();

  @Before
  public void printTestName(TestContext ctx) throws Exception {
    logger.info(">>> BEGIN {}.{}", getClass().getSimpleName(), testName.getMethodName());
  }

    @Override
    protected void initConnector() {
        connector = ClientConfig.CONNECT.connect(vertx, rule.secureOptions());
    }

  @Test
  public void testConnectionIsEncrypted(TestContext ctx) {
    connect(ctx.asyncAssertSuccess(conn -> {
      ctx.assertTrue(conn.isSSL());
      conn.close();
    }));
  }

  @Test
  public void testUntrustedServerCertificate(TestContext ctx) {
    DB2ConnectOptions options = rule.secureOptions().setSslOptions(new ClientSSLOptions());
    DB2Connection.connect(vertx, options).onComplete(ctx.asyncAssertFailure(err -> {
      assertSslFailure(ctx, err);
    }));
  }

  @Test
  public void testSslOnPlainPort(TestContext ctx) {
    ClientSSLOptions sslOptions = rule.secureOptions().getSslOptions().setSslHandshakeTimeout(1);
    DB2ConnectOptions options = rule.options().setSsl(true).setSslOptions(sslOptions);
    DB2Connection.connect(vertx, options).onComplete(ctx.asyncAssertFailure(err -> {
      assertSslFailure(ctx, err);
    }));
  }

  private static void assertSslFailure(TestContext ctx, Throwable err) {
    for (Throwable t = err; t != null; t = t.getCause()) {
      if (t instanceof SSLException) {
        return;
      }
    }
    ctx.fail(err);
  }

    @Override
    protected void cleanTestTable(TestContext ctx) {
        // use DELETE FROM because DB2 does not support TRUNCATE TABLE
        connect(ctx.asyncAssertSuccess(conn -> {
            conn
              .query("DELETE FROM mutable")
              .execute()
              .onComplete(ctx.asyncAssertSuccess(result -> {
                conn.close();
            }));
        }));
    }
}

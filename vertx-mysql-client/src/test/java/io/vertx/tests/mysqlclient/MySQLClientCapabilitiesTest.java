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

import io.vertx.core.Vertx;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.MySQLConnection;
import io.vertx.mysqlclient.MySQLException;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(VertxUnitRunner.class)
public class MySQLClientCapabilitiesTest extends MySQLTestBase {

  private static final String PREPARE_TESTING_TABLE_DATA = "CREATE TEMPORARY TABLE vehicle (\n" +
    "\tid INTEGER,\n" +
    "\ttype VARCHAR(20));\n" +
    "INSERT INTO vehicle VALUES (1, 'bike');\n";

  Vertx vertx;
  MySQLConnectOptions options;

  @Before
  public void setup() {
    vertx = Vertx.vertx();
    options = new MySQLConnectOptions(MySQLTestBase.options);
  }

  @After
  public void tearDown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }


  @Test
  public void testAffectedRowsEnabledClientCapability(TestContext ctx) {
    testAffectedRowsClientCapability(ctx, true, 0);
  }

  @Test
  public void testAffectedRowsDisabledClientCapability(TestContext ctx) {
    testAffectedRowsClientCapability(ctx, false, 1);
  }

  @Test
  public void testLocalFilesDisabledClientCapability(TestContext ctx) {
    MySQLConnection.connect(vertx, options).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .query("LOAD DATA LOCAL INFILE '/etc/passwd' INTO TABLE localinfile;")
        .execute()
        .onComplete(ctx.asyncAssertFailure(err -> {
          ctx.assertTrue(err instanceof MySQLException, "Expected a server error but got: " + err);
          int errorCode = ((MySQLException) err).getErrorCode();
          ctx.assertTrue(errorCode == 3948 || errorCode == 1148 || errorCode == 4166,
            "Expected the server to reject LOAD DATA LOCAL INFILE but got: " + err.getMessage());
          conn.close();
        }));
    }));
  }

  private void testAffectedRowsClientCapability(TestContext ctx, boolean useAffectedRows, int expectedRowCount) {
    MySQLConnectOptions connectOptions = options.setUseAffectedRows(useAffectedRows);
    MySQLConnection.connect(vertx, connectOptions).onComplete( ctx.asyncAssertSuccess(conn -> {
      conn
        .query(PREPARE_TESTING_TABLE_DATA)
        .execute()
        .onComplete(ctx.asyncAssertSuccess(res0 -> {
        conn
          .query("UPDATE vehicle SET type = 'bike' WHERE id = 1;")
          .execute()
          .onComplete(ctx.asyncAssertSuccess(res1 -> {
            ctx.assertEquals(expectedRowCount, res1.rowCount());
            conn.close();
          }));
      }));
    }));
  }
}

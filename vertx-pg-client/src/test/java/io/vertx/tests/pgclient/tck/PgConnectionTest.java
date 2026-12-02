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

import io.netty.util.internal.PlatformDependent;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.sqlclient.spi.DatabaseMetadata;
import io.vertx.tests.pgclient.junit.ContainerPgRule;
import io.vertx.tests.sqlclient.tck.ConnectionTestBase;
import org.junit.ClassRule;
import org.junit.runner.RunWith;

import static org.junit.Assume.assumeFalse;

@RunWith(VertxUnitRunner.class)
public class PgConnectionTest extends ConnectionTestBase {
  @ClassRule
  public static final ContainerPgRule rule = ContainerPgRule.SHARED_INSTANCE;

  @Override
  public void setUp() throws Exception {
    super.setUp();
    options = rule.options();
    connector = ClientConfig.CONNECT.connect(vertx, options);
  }

  @Override
  public void tearDown(TestContext ctx) {
    connector.close();
    super.tearDown(ctx);
  }

  @Override
  public void testCloseWithQueryInProgress(TestContext ctx) {
    // Skipped on Windows: the podman/WSL2 port-forwarding proxy tears the connection on the
    // TCP half-close sent by PgEncoder after Terminate, losing in-flight server responses
    assumeFalse(PlatformDependent.isWindows());
    super.testCloseWithQueryInProgress(ctx);
  }

  @Override
  public void testCloseWithErrorInProgress(TestContext ctx) {
    // Skipped on Windows: the podman/WSL2 port-forwarding proxy tears the connection on the
    // TCP half-close sent by PgEncoder after Terminate, losing in-flight server responses
    assumeFalse(PlatformDependent.isWindows());
    super.testCloseWithErrorInProgress(ctx);
  }

  @Override
  protected void validateDatabaseMetaData(TestContext ctx, DatabaseMetadata md) {
    ctx.assertTrue(md.majorVersion() >= 9);
    ctx.assertTrue(md.productName().contains("PostgreSQL"));
  }
}

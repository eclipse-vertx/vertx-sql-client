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
package io.vertx.tests.pgclient.junit;

import io.vertx.pgclient.PgConnectOptions;
import io.vertx.tests.pgclient.junit.ContainerPgRule.ServerContainer;
import org.junit.rules.ExternalResource;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.wait.strategy.LogMessageWaitStrategy;

import java.time.Duration;
import java.time.temporal.ChronoUnit;

import static io.vertx.pgclient.PgConnectOptions.DEFAULT_PORT;

/**
 * PostgreSQL test database with the pgvector extension.
 * <p>
 * Set the {@code vectorContainerFixedPort} system property to bind the server to the default port of the host.
 */
public class ContainerPgVectorRule extends ExternalResource {

  public static final ContainerPgVectorRule SHARED_INSTANCE = new ContainerPgVectorRule();

  private static final String USER = "postgres";
  private static final String PASSWORD = "postgres";

  private ServerContainer<?> server;
  private PgConnectOptions options;

  public PgConnectOptions options() {
    return new PgConnectOptions(options).setVectorTypeEnabled(true);
  }

  private synchronized PgConnectOptions startServer() {
    server = new ServerContainer<>("pgvector/pgvector:pg17")
      .withEnv("POSTGRES_DB", "postgres")
      .withEnv("POSTGRES_USER", USER)
      .withEnv("POSTGRES_PASSWORD", PASSWORD)
      .waitingFor(new LogMessageWaitStrategy()
        .withRegEx(".*database system is ready to accept connections.*\\s")
        .withTimes(2)
        .withStartupTimeout(Duration.of(60, ChronoUnit.SECONDS)))
      .withCommand("postgres", "-c", "fsync=off")
      .withClasspathResourceMapping("create-postgres-vector.sql", "/docker-entrypoint-initdb.d/create-postgres-vector.sql", BindMode.READ_ONLY);
    if (System.getProperties().containsKey("vectorContainerFixedPort")) {
      server.withFixedExposedPort(DEFAULT_PORT, DEFAULT_PORT);
    } else {
      server.withExposedPorts(DEFAULT_PORT);
    }
    server.start();
    return new PgConnectOptions()
      .setPort(server.getMappedPort(DEFAULT_PORT))
      .setHost(server.getHost())
      .setDatabase("postgres")
      .setUser(USER)
      .setPassword(PASSWORD);
  }

  private synchronized void stopServer() {
    if (server != null) {
      try {
        server.stop();
      } finally {
        server = null;
      }
    }
  }

  @Override
  protected void before() throws Throwable {
    if (server != null) {
      return;
    }
    options = startServer();
  }

  @Override
  protected void after() {
    if (this != SHARED_INSTANCE) {
      try {
        stopServer();
      } catch (Exception e) {
        e.printStackTrace();
      }
    }
  }
}

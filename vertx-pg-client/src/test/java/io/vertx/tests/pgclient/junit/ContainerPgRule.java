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
import io.vertx.sqlclient.PoolOptions;
import org.junit.rules.ExternalResource;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.InternetProtocol;
import org.testcontainers.containers.SelinuxContext;
import org.testcontainers.containers.wait.strategy.LogMessageWaitStrategy;

import java.io.File;
import java.nio.file.Files;
import java.time.Duration;
import java.time.temporal.ChronoUnit;

import static io.vertx.pgclient.PgConnectOptions.DEFAULT_PORT;

/**
 * Postgresql test database based on https://www.testcontainers.org
 * Require Docker
 * Testing can also be done on an external database by setting the system properties :
 *  - connection.uri
 *  - tls.connection.uri
 */
public class ContainerPgRule extends ExternalResource {

  private static final String connectionUri = System.getProperty("connection.uri");
  private static final String tlsConnectionUri = System.getProperty("tls.connection.uri");
  private static final String tlsForceConnectionUri = System.getProperty("tls.force.connection.uri");

  public static final ContainerPgRule SHARED_INSTANCE = new ContainerPgRule();

  private ServerContainer<?> server;
  private PgConnectOptions options;
  private String databaseVersion;
  private boolean ssl;
  private boolean forceSsl;
  private String user = "postgres";
  private File domainSocketMount;

  public ContainerPgRule ssl(boolean ssl) {
    this.ssl = ssl;
    return this;
  }

  public ContainerPgRule forceSsl(boolean forceSsl) {
    this.forceSsl = forceSsl;
    return this;
  }

  public PgConnectOptions options() {
    return new PgConnectOptions(options);
  }

  public PoolOptions poolOptions() {
    return new PoolOptions();
  }

  public ContainerPgRule user(String user) {
    if (user == null) {
      throw new NullPointerException();
    }
    this.user = user;
    return this;
  }

  private void initServer(String version) throws Exception {

    // Domain socket on Linux
    String osName = System.getProperty("os.name");
    if (osName != null && (osName.startsWith("Linux") || osName.startsWith("LINUX"))) {
      // Create temp file, length must be < 107 chars (Linux limitation)
      domainSocketMount = Files.createTempDirectory("postgresql_var_run").toFile();
      domainSocketMount.deleteOnExit();
      domainSocketMount.setReadable(true, false);
      domainSocketMount.setWritable(true, false);
      domainSocketMount.setExecutable(true, false);
    }

    server = new ServerContainer<>("postgres:" + version)
      .withEnv("POSTGRES_DB", "postgres")
      .withEnv("POSTGRES_USER", user)
      .withEnv("POSTGRES_PASSWORD", "postgres")
      .waitingFor(new LogMessageWaitStrategy()
        .withRegEx(".*database system is ready to accept connections.*\\s")
        .withTimes(2)
        .withStartupTimeout(Duration.of(60, ChronoUnit.SECONDS)))
      .withCommand("postgres", "-c", "fsync=off")
      .withClasspathResourceMapping("create-postgres.sql", "/docker-entrypoint-initdb.d/create-postgres.sql", BindMode.READ_ONLY, SelinuxContext.SHARED);

    if (domainSocketMount != null) {
      server.addFileSystemBind(domainSocketMount.getAbsolutePath(), "/run/postgresql", BindMode.READ_WRITE, SelinuxContext.SHARED);
    }

    if (ssl) {
      server
        .withClasspathResourceMapping("tls/server.crt", "/server.crt", BindMode.READ_ONLY, SelinuxContext.SHARED)
        .withClasspathResourceMapping("tls/server.key", "/server.key", BindMode.READ_ONLY, SelinuxContext.SHARED)
        .withClasspathResourceMapping("tls/ssl.sh", "/docker-entrypoint-initdb.d/ssl.sh", BindMode.READ_ONLY, SelinuxContext.SHARED);
        if (forceSsl) {
          server
            .withClasspathResourceMapping("tls/pg_hba.conf", "/tmp/pg_hba.conf", BindMode.READ_ONLY, SelinuxContext.SHARED)
            .withClasspathResourceMapping("tls/force_ssl.sh", "/docker-entrypoint-initdb.d/force_ssl.sh", BindMode.READ_ONLY, SelinuxContext.SHARED);
        }
    }
    if (System.getProperties().containsKey("containerFixedPort")) {
      server.withFixedExposedPort(DEFAULT_PORT, DEFAULT_PORT);
    } else {
      server.withExposedPorts(DEFAULT_PORT);
    }
  }

  public String domainSocketPath() {
    return domainSocketMount != null ? domainSocketMount.getAbsolutePath() : null;
  }

  public static boolean isTestingWithExternalDatabase() {
    return isSystemPropertyValid(connectionUri) || isSystemPropertyValid(tlsConnectionUri) || isSystemPropertyValid(tlsForceConnectionUri);
  }

  private static boolean isSystemPropertyValid(String systemProperty) {
    return systemProperty != null && !systemProperty.isEmpty();
  }

  public synchronized PgConnectOptions startServer(String databaseVersion) throws Exception {
    initServer(databaseVersion);
    server.start();

    return new PgConnectOptions()
      .setPort(server.getMappedPort(DEFAULT_PORT))
      .setHost(server.getHost())
        .setDatabase("postgres")
        .setUser(user)
        .setPassword("postgres");
  }

  private static String getPostgresVersion() {
    String specifiedVersion = System.getProperty("embedded.postgres.version");
    String version;
    if (specifiedVersion == null || specifiedVersion.isEmpty()) {
      // if version is not specified then V16 will be used by default
      version = "16";
    } else {
      version = specifiedVersion;
    }

    return version;
  }

  public static boolean isAtLeastPg17() {
    String version = getPostgresVersion();
    try {
      int majorVersion = Integer.parseInt(version.split("\\.")[0]);
      return majorVersion >= 17;
    } catch (NumberFormatException e) {
      // If we can't parse, assume it's not 17+
      return false;
    }
  }

  public synchronized void stopServer() {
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
    // use an external database for testing
    if (isTestingWithExternalDatabase()) {

      if (ssl) {
        if (forceSsl) {
          options = PgConnectOptions.fromUri(tlsForceConnectionUri);
        } else {
          options = PgConnectOptions.fromUri(tlsConnectionUri);
        }
      }
      else {
        options = PgConnectOptions.fromUri(connectionUri);
      }

      return;
    }

    // We do not need to launch another server if it's a shared instance
    if (this.server != null) {
      return;
    }

    this.databaseVersion =  getPostgresVersion();
    options = startServer(databaseVersion);
  }

  @Override
  protected void after() {
    if (!isTestingWithExternalDatabase() && this != SHARED_INSTANCE) {
      try {
        stopServer();
      } catch (Exception e) {
        e.printStackTrace();
      }
    }
  }

  private static class ServerContainer<SELF extends ServerContainer<SELF>> extends GenericContainer<SELF> {

    public ServerContainer(String dockerImageName) {
      super(dockerImageName);
    }

    public SELF withFixedExposedPort(int hostPort, int containerPort) {
      super.addFixedExposedPort(hostPort, containerPort, InternetProtocol.TCP);
      return self();
    }
  }
}

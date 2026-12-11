/*
 * Copyright (c) 2011-2021 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package tests.oracleclient.junit;

import io.vertx.oracleclient.OracleConnectOptions;
import org.junit.rules.ExternalResource;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.InternetProtocol;
import org.testcontainers.containers.SelinuxContext;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.IOException;
import java.time.Duration;

public class OracleRule extends ExternalResource {

  public static final OracleRule SHARED_INSTANCE = new OracleRule();

  private static final String IMAGE = "gvenzl/oracle-free";
  private static final String USER = "vertx";
  private static final String PASSWORD = "vertx";
  private static final int PORT = 1521;

  private ServerContainer<?> server;
  private OracleConnectOptions options;

  @Override
  protected void before() throws IOException {
    String connectionUri = System.getProperty("connection.uri");
    if (!isNullOrEmpty(connectionUri)) {
      // use an external database for testing
      options = OracleConnectOptions.fromUri(connectionUri);
      // we need to fix the database and services properties when passing the connection string
      // using the java system property to keep the same behavior as without it
      // see startOracle() where we explicitly use setDatabase() and not setServiceName()
      options.setDatabase(options.getServiceName());
      options.setServiceName(null);
    } else if (server == null) {
      options = startOracle();
    }
  }

  private boolean isNullOrEmpty(String s) {
    return s == null || s.isEmpty();
  }

  @Override
  protected void after() {
    if (isNullOrEmpty(System.getProperty("connection.uri")) && this != SHARED_INSTANCE) {
      stopOracle();
    }
  }

  private OracleConnectOptions startOracle() throws IOException {
    String containerVersion = System.getProperty("oracle-container.version");
    containerVersion = isNullOrEmpty(containerVersion) ? "23-slim-faststart" : containerVersion;

    String image = IMAGE + ":" + containerVersion;

    server = new ServerContainer<>(image)
      .withEnv("ORACLE_PASSWORD", PASSWORD)
      .withEnv("APP_USER", USER)
      .withEnv("APP_USER_PASSWORD", PASSWORD)
      .withExposedPorts(PORT)
      .withClasspathResourceMapping("tck/import.sql", "/container-entrypoint-initdb.d/import.sql", BindMode.READ_ONLY, SelinuxContext.SHARED)
      .withLogConsumer(of -> System.out.print("[ORACLE] " + of.getUtf8String()))
      .waitingFor(
        Wait.forLogMessage(".*DATABASE IS READY TO USE!.*\\n", 1)
      )
      .withStartupTimeout(Duration.ofMinutes(15));
    if (System.getProperties().containsKey("containerFixedPort")) {
      server.withFixedExposedPort(PORT, PORT);
    }

    server.start();

    return new OracleConnectOptions()
      .setHost(server.getHost())
      .setPort(server.getMappedPort(PORT))
      .setUser(USER)
      .setPassword(PASSWORD)
      .setDatabase("freepdb1");
  }

  private void stopOracle() {
    if (server != null) {
      try {
        server.stop();
      } finally {
        server = null;
      }
    }
  }

  public OracleConnectOptions options() {
    OracleConnectOptions opts = new OracleConnectOptions(options);
    if (Boolean.getBoolean("oracle.useVirtualThreads")) {
      opts.setUseVirtualThreads(true);
    }
    return opts;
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

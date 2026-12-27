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

import io.vertx.core.json.JsonObject;
import io.vertx.pgclient.ChannelBinding;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.SslMode;
import io.vertx.pgclient.SslNegotiation;
import io.vertx.sqlclient.SqlConnectOptions;
import org.junit.Assert;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.ServiceConfigurationError;

import static org.junit.Assert.*;

/**
 * @author Billy Yuan <billy112487983@gmail.com>
 */
public class PgConnectOptionsTest {
  private String connectionUri;
  private PgConnectOptions expectedConfiguration;
  private PgConnectOptions actualConfiguration;

  @Test
  public void testValidUri1() {
    connectionUri = "postgresql://";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions();

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri2() {
    connectionUri = "postgresql://myhost";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri3() {
    connectionUri = "postgresql://myhost:5433";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setPort(5433);

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri4() {
    connectionUri = "postgresql://myhost/mydb";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setDatabase("mydb");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri5() {
    connectionUri = "postgresql://user@myhost";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setUser("user")
      .setHost("myhost");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri6() {
    connectionUri = "postgresql://user:secret@myhost";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setUser("user")
      .setPassword("secret")
      .setHost("myhost");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri7() {
    connectionUri = "postgresql://other@localhost/otherdb?port=5433&password=secret";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setUser("other")
      .setPassword("secret")
      .setHost("localhost")
      .setPort(5433)
      .setDatabase("otherdb");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri8() {
    connectionUri = "postgresql:///dbname?host=/var/lib/postgresql";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("/var/lib/postgresql")
      .setDatabase("dbname");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri9() {
    connectionUri = "postgresql://%2Fvar%2Flib%2Fpostgresql/dbname";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("/var/lib/postgresql")
      .setDatabase("dbname");

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri10() {
    connectionUri = "postgresql://user@myhost?sslmode=require";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setUser("user")
      .setSslMode(SslMode.REQUIRE);

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUriSslNegotiationDirect() {
    connectionUri = "postgresql://user@myhost?sslnegotiation=direct";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setUser("user")
      .setSslNegotiation(SslNegotiation.DIRECT);

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUriChannelBindingRequire() {
    connectionUri = "postgresql://user@myhost?channel_binding=require";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setUser("user")
      .setChannelBinding(ChannelBinding.REQUIRE);

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUriHstoreTypeEnabled() {
    connectionUri = "postgresql://user@myhost?hstore_type_enabled=true";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setUser("user")
      .setHstoreTypeEnabled(true);

    assertEquals(expectedConfiguration, actualConfiguration);
    assertTrue(actualConfiguration.isHstoreTypeEnabled());
    assertFalse(PgConnectOptions.fromUri("postgresql://user@myhost").isHstoreTypeEnabled());
  }

  @Test
  public void testHstoreTypeEnabledCopyAndJson() {
    PgConnectOptions options = new PgConnectOptions().setHstoreTypeEnabled(true);
    assertTrue(new PgConnectOptions(options).isHstoreTypeEnabled());
    assertTrue(new PgConnectOptions(options.toJson()).isHstoreTypeEnabled());
    assertFalse(new PgConnectOptions().isHstoreTypeEnabled());
  }

  @Test
  public void testUseLayer7ProxyCopyAndJson() {
    PgConnectOptions options = new PgConnectOptions().setUseLayer7Proxy(true);
    assertTrue(new PgConnectOptions(options).getUseLayer7Proxy());
    assertTrue(new PgConnectOptions((SqlConnectOptions) options).getUseLayer7Proxy());
    assertTrue(new PgConnectOptions(options.toJson()).getUseLayer7Proxy());
    assertFalse(new PgConnectOptions().getUseLayer7Proxy());
  }

  @Test
  public void testValidUri11() {
    connectionUri = "postgresql://user@myhost?application_name=myapp";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    Map<String, String> expectedProperties = new HashMap<>();
    expectedProperties.put("application_name", "myapp");

    expectedConfiguration = new PgConnectOptions()
      .setHost("myhost")
      .setUser("user")
      .setProperties(expectedProperties);

    assertEquals(expectedConfiguration, actualConfiguration);
  }

  @Test
  public void testValidUri12() {
    connectionUri = "postgresql://?fallback_application_name=myapp&search_path=myschema&options=--foo%3Dbar";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);

    Map<String, String> expectedProperties = new HashMap<>();
    expectedProperties.put("fallback_application_name", "myapp");
    expectedProperties.put("search_path", "myschema");
    expectedProperties.put("options", "--foo=bar");

    expectedConfiguration = new PgConnectOptions()
      .setProperties(expectedProperties);

    assertEquals(expectedConfiguration, actualConfiguration);
  }


  @Test(expected = IllegalArgumentException.class)
  public void testInvalidUri1() {
    connectionUri = "postgrsql://username";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testInvalidUri2() {
    connectionUri = "postgresql://username:password@loc//dbname";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testInvalidUri3() {
    connectionUri = "postgresql://user@:passowrd@localhost/dbname/qwer";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testInvalidUri4() {
    connectionUri = "postgresql://user:password@localhost:655355/dbname";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testInvalidUri5() {
    connectionUri = "postgresql://user@localhost?port=1234&port";
    actualConfiguration = PgConnectOptions.fromUri(connectionUri);
  }

  @Test
  public void testMerge() {
    PgConnectOptions options = new PgConnectOptions();
    options.setUser("the-user");
    options.setPassword("the-password");
    options.setReconnectAttempts(3);
    JsonObject conf = new JsonObject();
    conf.put("database", "the-database");
    conf.put("host", "the-host");
    conf.put("port", 1234);
    conf.put("port", 1234);
    conf.put("pipeliningLimit", 5);
    conf.put("reconnectInterval", 10);
    options = options.merge(conf);
    Assert.assertEquals("the-user", options.getUser());
    Assert.assertEquals("the-password", options.getPassword());
    Assert.assertEquals("the-database", options.getDatabase());
    Assert.assertEquals("the-host", options.getHost());
    Assert.assertEquals(1234, options.getPort());
    Assert.assertEquals(5, options.getPipeliningLimit());
    Assert.assertEquals(10, options.getReconnectInterval());
    Assert.assertEquals(3, options.getReconnectAttempts());
  }

  @Test
  public void testGeneric() {
    PgConnectOptions options = (PgConnectOptions) SqlConnectOptions.fromUri("postgresql://myhost:5433");
    Assert.assertEquals("myhost", options.getHost());
    Assert.assertEquals(5433, options.getPort());
    try {
      SqlConnectOptions.fromUri("postgresql://username:password@loc//dbname");
      fail();
    } catch (IllegalArgumentException ignore) {
    }
    try {
      SqlConnectOptions.fromUri("whatever://myhost:5433");
      fail();
    } catch (ServiceConfigurationError ignore) {
    }
  }

  private static void assertEquals(PgConnectOptions expectedConfiguration, PgConnectOptions actualConfiguration) {
    Assert.assertEquals(expectedConfiguration.toJson(), actualConfiguration.toJson());
  }
}

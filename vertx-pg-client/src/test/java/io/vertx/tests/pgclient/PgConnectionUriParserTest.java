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
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static io.vertx.pgclient.impl.PgConnectionUriParser.parse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * @author Billy Yuan <billy112487983@gmail.com>
 */
public class PgConnectionUriParserTest {
  private String uri;
  private JsonObject actualParsedResult;
  private JsonObject expectedParsedResult;

  @Test
  public void testParsingUriSchemeDesignator() {
    uri = "postgresql://";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject();

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingAnotherUriSchemeDesignator() {
    uri = "postgres://";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject();

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUriSchemeDesignator() {
    uri = "posttgres://localhost";
    actualParsedResult = parse(uri);
  }

  @Test
  public void testParsingUser() {
    uri = "postgres://user@";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "user");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingPassword() {
    uri = "postgresql://user:secret@";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "user")
      .put("password", "secret");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingHost() {
    uri = "postgresql://localhost";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingIpv4Address() {
    uri = "postgresql://192.168.1.1";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "192.168.1.1");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingIpv6Address() {
    uri = "postgresql://[2001:db8::1234]";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "2001:db8::1234");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingPort() {
    uri = "postgresql://:1234";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("port", 1234);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingDbName() {
    uri = "postgres:///mydb";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("database", "mydb");

    assertEquals(expectedParsedResult, actualParsedResult);
  }


  @Test
  public void testParsingOneParameter() {
    uri = "postgresql://?user=other";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "other");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingParameters() {
    uri = "postgresql://?user=other&password=secret&port=1234";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "other")
      .put("password", "secret")
      .put("port", 1234);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingHostAndParameters() {
    uri = "postgresql://localhost?user=other&password=secret";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("user", "other")
      .put("password", "secret");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingUserWithoutPassword() {
    uri = "postgresql://user@";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "user");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingPasswordWithoutUser() {
    uri = "postgresql://:secret@";
    actualParsedResult = parse(uri);
  }

  @Test
  public void testParsingHostWithPort() {
    uri = "postgresql://localhost:1234";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("port", 1234);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingPortAndDbName() {
    uri = "postgresql://:1234/mydb";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("port", 1234)
      .put("database", "mydb");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingUserAndParameters() {
    uri = "postgresql://user@?host=localhost&port=1234";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "user")
      .put("host", "localhost")
      .put("port", 1234);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingDomainSocket() {
    uri = "postgresql://%2Fvar%2Flib%2Fpostgresql";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "/var/lib/postgresql");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingDomainSocketInParameter() {
    uri = "postgresql://?host=/var/lib/postgresql";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "/var/lib/postgresql");

    assertEquals(expectedParsedResult, actualParsedResult);
  }


  @Test
  public void testParsingUriWithOverridenParameters() {
    uri = "postgresql://localhost/mydb?host=myhost&port=1234";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "myhost")
      .put("database", "mydb")
      .put("port", 1234);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingFullUri() {
    uri = "postgresql://dbuser:secretpassword@database.server.com:3211/mydb";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "dbuser")
      .put("password", "secretpassword")
      .put("host", "database.server.com")
      .put("port", 3211)
      .put("database", "mydb");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingParameterSslMode() {
    uri = "postgresql://?host=localhost&port=1234&sslmode=require";

    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("port", 1234)
      .put("sslMode", "REQUIRE");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingParameterSslNegotiationPostgres() {
    uri = "postgresql://?host=localhost&port=1234&sslnegotiation=postgres";

    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("port", 1234)
      .put("sslNegotiation", "POSTGRES");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingParameterSslNegotiationDirect() {
    uri = "postgresql://?host=localhost&port=1234&sslnegotiation=direct";

    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("port", 1234)
      .put("sslNegotiation", "DIRECT");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidSslNegotiation() {
    uri = "postgresql://?sslnegotiation=invalid";
    parse(uri);
  }

  @Test
  public void testParsingParameterVectorTypeEnabled() {
    uri = "postgresql://?host=localhost&vector_type_enabled=true";

    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("vectorTypeEnabled", true);

    assertEquals(expectedParsedResult, actualParsedResult);

    uri = "postgresql://?host=localhost&VECTOR_TYPE_ENABLED=FALSE";

    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("host", "localhost")
      .put("vectorTypeEnabled", false);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidVectorTypeEnabled() {
    uri = "postgresql://?vector_type_enabled=yes";
    parse(uri);
  }

  @Test
  public void testParsingProperties() {
    uri = "postgresql://?application_name=myapp&search_path=myschema";

    actualParsedResult = parse(uri);

    Map<String, String> expectedProperties = new HashMap<>();
    expectedProperties.put("application_name", "myapp");
    expectedProperties.put("search_path", "myschema");

    expectedParsedResult = new JsonObject()
      .put("properties", expectedProperties);

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri1() {
    uri = "postgresql://us@er@@";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri2() {
    uri = "postgresql://user/mydb//";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri3() {
    uri = "postgresql:///dbname/?host=localhost";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri4() {
    uri = "postgresql://user::1234";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri5() {
    uri = "postgresql://@:1234";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri6() {
    uri = "postgresql://:123:";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidUri7() {
    uri = "postgresql://@@/dbname?host";
    actualParsedResult = parse(uri);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testParsingInvalidSslmode() {
    uri = "postgresql://?sslmode=invalidsslmode";
    actualParsedResult = parse(uri);
  }

  @Test
  public void testParsingUserInfoContainExclamationMark(){
    uri = "postgresql://user!name:dd!dd@127.0.0.1:1234/dbname";
    actualParsedResult = parse(uri);
  }

  @Test
  public void testParsingSchemaContainExclamationMark(){
    uri = "postgresql://username:dddd@127.0.0.1:1234/!dbname";
    actualParsedResult = parse(uri);
  }

  @Test
  public void testParsingUserInfoContainAsterisk(){
    uri = "postgresql://user*name:dd*dd@127.0.0.1:1234/dbname";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "user*name")
      .put("password", "dd*dd")
      .put("host", "127.0.0.1")
      .put("port", 1234)
      .put("database", "dbname");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testParsingSchemaContainAsterisk(){
    uri = "postgresql://username:dddd@127.0.0.1:1234/*dbname";
    actualParsedResult = parse(uri);

    expectedParsedResult = new JsonObject()
      .put("user", "username")
      .put("password", "dddd")
      .put("host", "127.0.0.1")
      .put("port", 1234)
      .put("database", "*dbname");

    assertEquals(expectedParsedResult, actualParsedResult);
  }

  @Test
  public void testPartialMatching(){
    uri = "not_pg://username:dddd@127.0.0.1:1234/*dbname";
    actualParsedResult = parse(uri, false);
    assertNull(actualParsedResult);
  }
}

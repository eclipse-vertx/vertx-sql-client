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

package io.vertx.tests.pgclient.data;

import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.ext.unit.TestContext;
import io.vertx.pgclient.PgBuilder;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.PgConnection;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.Tuple;
import io.vertx.tests.pgclient.PgTestBase;
import io.vertx.tests.pgclient.junit.ContainerPgRule;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.util.*;
import java.util.function.Function;

public class HstoreTypeTest extends PgTestBase {

  private static final String LITERAL = "'a=>1, b=>NULL, \"c d\"=>\"x\\\"y\\\\z\", e=>\"\", \"=>\"=>\"é, ü\", \"\"=>\"empty key\", n=>\"NULL\", emoji=>\"\uD83D\uDE00\"'::hstore";

  private Vertx vertx;
  private PgConnectOptions hstoreOptions;

  @Before
  public void setup() throws Exception {
    super.setup();
    vertx = Vertx.vertx();
    hstoreOptions = new PgConnectOptions(options).setHstoreTypeEnabled(true);
  }

  @After
  public void teardown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  private static Map<String, String> expected() {
    Map<String, String> map = new HashMap<>();
    map.put("a", "1");
    map.put("b", null);
    map.put("c d", "x\"y\\z");
    map.put("e", "");
    map.put("=>", "é, ü");
    map.put("", "empty key");
    map.put("n", "NULL");
    map.put("emoji", "\uD83D\uDE00");
    return map;
  }

  @Test
  public void testDecodeSimpleQuery(TestContext ctx) {
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .query("SELECT " + LITERAL + " AS h, ''::hstore AS empty, NULL::hstore AS missing")
        .execute()
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          Row row = rows.iterator().next();
          ctx.assertEquals(expected(), row.getValue("h"));
          ctx.assertEquals(expected(), row.get(Map.class, 0));
          ctx.assertEquals(Collections.emptyMap(), row.getValue("empty"));
          ctx.assertNull(row.getValue("missing"));
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testDecodePreparedQuery(TestContext ctx) {
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .preparedQuery("SELECT " + LITERAL + " AS h, ''::hstore AS empty, NULL::hstore AS missing")
        .execute()
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          Row row = rows.iterator().next();
          ctx.assertEquals(expected(), row.getValue("h"));
          ctx.assertEquals(expected(), row.get(Map.class, 0));
          ctx.assertEquals(Collections.emptyMap(), row.getValue("empty"));
          ctx.assertNull(row.getValue("missing"));
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testEncode(TestContext ctx) {
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .preparedQuery("SELECT $1::hstore AS h, $1::hstore = " + LITERAL + " AS same, $2::hstore AS empty, $3::hstore AS missing")
        .execute(Tuple.of(expected(), Collections.emptyMap(), null))
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          Row row = rows.iterator().next();
          ctx.assertEquals(expected(), row.getValue("h"));
          ctx.assertTrue(row.getBoolean("same"));
          ctx.assertEquals(Collections.emptyMap(), row.getValue("empty"));
          ctx.assertNull(row.getValue("missing"));
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testEncodeColumn(TestContext ctx) {
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .query("CREATE TEMPORARY TABLE hstore_test (id INT, h hstore)")
        .execute()
        .compose(v -> conn.preparedQuery("INSERT INTO hstore_test (id, h) VALUES ($1, $2) RETURNING h").execute(Tuple.of(1, expected())))
        .compose(rows -> {
          ctx.assertEquals(expected(), rows.iterator().next().getValue("h"));
          return conn.preparedQuery("SELECT id FROM hstore_test WHERE h -> $1 = $2").execute(Tuple.of("c d", "x\"y\\z"));
        })
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          ctx.assertEquals(1, rows.size());
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testEncodeInvalidValue(TestContext ctx) {
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .preparedQuery("SELECT $1::hstore AS h")
        .execute(Tuple.of(Collections.singletonMap("a", 1)))
        .onComplete(ctx.asyncAssertFailure(err -> {
          ctx.assertTrue(err.getMessage().contains("The keys of an hstore value must be non-null strings"), err.getMessage());
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testEncodeInferredType(TestContext ctx) {
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .preparedQuery("SELECT pg_typeof($1)::text AS t")
        .execute(Tuple.of(expected()))
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          ctx.assertEquals("hstore", rows.iterator().next().getString("t"));
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testEncodeBatch(TestContext ctx) {
    List<Tuple> batch = new ArrayList<>();
    batch.add(Tuple.of(1, expected()));
    batch.add(Tuple.of(2, Collections.emptyMap()));
    batch.add(Tuple.tuple().addInteger(3).addValue(null));
    PgConnection.connect(vertx, hstoreOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .query("CREATE TEMPORARY TABLE hstore_batch (id INT, h hstore)")
        .execute()
        .compose(v -> conn.preparedQuery("INSERT INTO hstore_batch (id, h) VALUES ($1, $2)").executeBatch(batch))
        .compose(v -> conn.preparedQuery("SELECT h FROM hstore_batch ORDER BY id").execute())
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          List<Object> values = new ArrayList<>();
          rows.forEach(row -> values.add(row.getValue("h")));
          ctx.assertEquals(Arrays.asList(expected(), Collections.emptyMap(), null), values);
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testPool(TestContext ctx) {
    Pool pool = PgBuilder.pool().connectingTo(hstoreOptions).using(vertx).build();
    pool
      .preparedQuery("SELECT $1::hstore AS h")
      .execute(Tuple.of(expected()))
      .onComplete(ctx.asyncAssertSuccess(rows -> {
        ctx.assertEquals(expected(), rows.iterator().next().getValue("h"));
        pool.close().onComplete(ctx.asyncAssertSuccess());
      }));
  }

  @Test
  public void testDisabledSimpleQuery(TestContext ctx) {
    PgConnection.connect(vertx, options).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .query("SELECT 'a=>1, b=>NULL'::hstore AS h")
        .execute()
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          ctx.assertEquals("\"a\"=>\"1\", \"b\"=>NULL", rows.iterator().next().getValue("h"));
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testDisabledPreparedQuery(TestContext ctx) {
    PgConnection.connect(vertx, options).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn
        .preparedQuery("SELECT $1::hstore AS h")
        .execute(Tuple.of("a=>1, b=>NULL"))
        .onComplete(ctx.asyncAssertSuccess(rows -> {
          ctx.assertEquals("\"a\"=>\"1\", \"b\"=>NULL", rows.iterator().next().getValue("h"));
          conn.close().onComplete(ctx.asyncAssertSuccess());
        }));
    }));
  }

  @Test
  public void testExtensionNotCreated(TestContext ctx) {
    withDatabase(ctx, "hstore_missing", database -> PgConnection
      .connect(vertx, new PgConnectOptions(hstoreOptions).setDatabase(database))
      .compose(conn -> conn
        .query("CREATE EXTENSION hstore")
        .execute()
        .compose(v -> conn.preparedQuery("SELECT 'a=>1'::hstore AS h").execute())
        .eventually(conn::close))
      .map(rows -> {
        ctx.assertEquals("\"a\"=>\"1\"", rows.iterator().next().getValue("h"));
        return null;
      }));
  }

  @Test
  public void testExtensionInOtherSchema(TestContext ctx) {
    withDatabase(ctx, "hstore_schema", database -> PgConnection
      .connect(vertx, new PgConnectOptions(options).setDatabase(database))
      .compose(conn -> conn
        .query("CREATE SCHEMA ext")
        .execute()
        .compose(v -> conn.query("CREATE EXTENSION hstore SCHEMA ext").execute())
        .eventually(conn::close))
      .compose(v -> PgConnection.connect(vertx, new PgConnectOptions(hstoreOptions).setDatabase(database)))
      .compose(conn -> conn
        .preparedQuery("SELECT $1::ext.hstore AS h")
        .execute(Tuple.of(expected()))
        .eventually(conn::close))
      .map(rows -> {
        ctx.assertEquals(expected(), rows.iterator().next().getValue("h"));
        return null;
      }));
  }

  @Test
  public void testLookupFailure(TestContext ctx) {
    String role = "hstore_limited";
    withDatabase(ctx, "hstore_denied", database -> PgConnection
      .connect(vertx, new PgConnectOptions(options).setDatabase(database))
      .compose(conn -> conn
        .query("REVOKE SELECT ON pg_catalog.pg_depend FROM PUBLIC")
        .execute()
        .compose(v -> conn.query("DROP ROLE IF EXISTS " + role).execute())
        .compose(v -> conn.query("CREATE ROLE " + role + " LOGIN PASSWORD 'limited'").execute())
        .eventually(conn::close))
      .compose(v -> PgConnection.connect(vertx, new PgConnectOptions(hstoreOptions).setDatabase(database).setUser(role).setPassword("limited")))
      .compose(conn -> conn
        .preparedQuery("SELECT $1::text AS t")
        .execute(Tuple.of("ok"))
        .eventually(conn::close))
      .map(rows -> {
        ctx.assertEquals("ok", rows.iterator().next().getString("t"));
        return null;
      })
      .eventually(() -> PgConnection
        .connect(vertx, options)
        .compose(conn -> conn.query("DROP ROLE IF EXISTS " + role).execute().eventually(conn::close))));
  }

  private void withDatabase(TestContext ctx, String database, Function<String, Future<?>> test) {
    Assume.assumeFalse(ContainerPgRule.isTestingWithExternalDatabase());
    PgConnection.connect(vertx, options).onComplete(ctx.asyncAssertSuccess(admin -> {
      admin
        .query("DROP DATABASE IF EXISTS " + database)
        .execute()
        .compose(v -> admin.query("CREATE DATABASE " + database).execute())
        .compose(v -> test.apply(database))
        .eventually(() -> admin.query("DROP DATABASE IF EXISTS " + database).execute())
        .eventually(admin::close)
        .onComplete(ctx.asyncAssertSuccess());
    }));
  }
}

package io.vertx.tests.sqlclient.spi.backend;

import io.vertx.core.Completable;
import io.vertx.core.Context;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.net.NetClientOptions;
import io.vertx.core.net.SocketAddress;
import io.vertx.core.spi.metrics.ClientMetrics;
import io.vertx.core.tracing.TracingPolicy;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.PoolOptions;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.RowIterator;
import io.vertx.sqlclient.RowSet;
import io.vertx.sqlclient.SqlConnectOptions;
import io.vertx.sqlclient.SqlConnection;
import io.vertx.sqlclient.desc.ColumnDescriptor;
import io.vertx.sqlclient.impl.RowBase;
import io.vertx.sqlclient.spi.connection.Connection;
import io.vertx.sqlclient.internal.PoolInternal;
import io.vertx.sqlclient.internal.QueryResultHandler;
import io.vertx.sqlclient.internal.RowDescriptorBase;
import io.vertx.sqlclient.spi.connection.ConnectionContext;
import io.vertx.sqlclient.spi.protocol.CommandBase;
import io.vertx.sqlclient.spi.protocol.CommandScheduler;
import io.vertx.sqlclient.spi.protocol.SimpleQueryCommand;
import io.vertx.sqlclient.spi.connection.ConnectionFactory;
import io.vertx.sqlclient.spi.DatabaseMetadata;
import io.vertx.sqlclient.spi.DriverBase;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.sql.JDBCType;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collector;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

@RunWith(VertxUnitRunner.class)
public class DriverBaseTest {

  private static class VarcharColumnDescriptor implements ColumnDescriptor {

    private final String name;

    public VarcharColumnDescriptor(String name) {
      this.name = name;
    }

    @Override
    public String name() {
      return name;
    }
    @Override
    public boolean isArray() {
      return false;
    }
    @Override
    public String typeName() {
      return "VARCHAR";
    }
    @Override
    public JDBCType jdbcType() {
      return JDBCType.VARCHAR;
    }
  }

  private interface QueryAction {
    void execute(SimpleQueryCommand<?> cmd, Completable<Boolean> handler);
  }

  private static Connection fakeConnection() {
    return fakeConnection(context -> {}, () -> {}, null);
  }

  private static Connection fakeConnection(Consumer<ConnectionContext> init, Runnable close, QueryAction query) {
    return fakeConnection(init, promise -> {
      close.run();
      promise.succeed();
    }, query);
  }

  private static Connection fakeConnection(Consumer<ConnectionContext> init, Consumer<Completable<Void>> close, QueryAction query) {
    return new Connection() {
      @Override
      public TracingPolicy tracingPolicy() {
        return null;
      }
      @Override
      public SocketAddress server() {
        return null;
      }
      @Override
      public String database() {
        return "";
      }
      @Override
      public String user() {
        return "";
      }
      @Override
      public ClientMetrics metrics() {
        return null;
      }
      @Override
      public void init(ConnectionContext context) {
        init.accept(context);
      }
      @Override
      public boolean isSsl() {
        return false;
      }
      @Override
      public boolean isValid() {
        return true;
      }
      @Override
      public int pipeliningLimit() {
        return 1;
      }
      @Override
      public DatabaseMetadata databaseMetadata() {
        throw new UnsupportedOperationException();
      }
      @Override
      public void close(ConnectionContext holder, Completable<Void> promise) {
        close.accept(promise);
      }
      @Override
      public <R> void schedule(CommandBase<R> cmd, Completable<R> handler) {
        if (cmd instanceof SimpleQueryCommand) {
          SimpleQueryCommand<?> simpleQueryCmd = (SimpleQueryCommand<?>) cmd;
          if (query != null) {
            query.execute(simpleQueryCmd, (Completable<Boolean>) handler);
          } else {
            scheduleQueryCommand(simpleQueryCmd, (Completable<Boolean>) handler);
          }
        } else {
          handler.fail(new UnsupportedOperationException());
        }
      }
      private <T, A> void scheduleQueryCommand(SimpleQueryCommand<T> simpleQuery, Completable<Boolean> handler) {
        QueryResultHandler<T> qrh = simpleQuery.resultHandler();
        Collector<Row, A, T> collector = (Collector<Row, A, T>) simpleQuery.collector();
        A container = collector.supplier().get();
        BiConsumer<A, Row> accumulator = collector.accumulator();
        RowDescriptorBase rowDescriptor = new RowDescriptorBase(new ColumnDescriptor[]{new VarcharColumnDescriptor("value")});
        Row row = new RowBase(rowDescriptor);
        row.addValue("Hello " + simpleQuery.sql());
        accumulator.accept(container, row);
        T result = collector.finisher().apply(container);
        qrh.handleResult(0, 1, rowDescriptor
          , result, null);
        handler.succeed(true);
      }
    };
  }

  private static DriverBase<SqlConnectOptions> createDriver(
    java.util.function.Function<Connection, Future<Void>> afterAcquire,
    java.util.function.Function<Connection, Future<Void>> beforeRecycle) {
    return createDriver(context -> Future.succeededFuture(fakeConnection()), afterAcquire, beforeRecycle);
  }

  private static DriverBase<SqlConnectOptions> createDriver(
    java.util.function.Function<Context, Future<Connection>> connector,
    java.util.function.Function<Connection, Future<Void>> afterAcquire,
    java.util.function.Function<Connection, Future<Void>> beforeRecycle) {
    return new DriverBase<>("generic", afterAcquire, beforeRecycle) {
      @Override
      public ConnectionFactory<SqlConnectOptions> createConnectionFactory(Vertx vertx, NetClientOptions transportOptions) {
        return new ConnectionFactory<>() {
          @Override
          public Future<Connection> connect(Context context, SqlConnectOptions options) {
            return connector.apply(context);
          }

          @Override
          public Future<Void> close() {
            return Future.succeededFuture();
          }
        };
      }

      @Override
      public SqlConnectOptions parseConnectionUri(String uri) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean acceptsOptions(SqlConnectOptions connectOptions) {
        return true;
      }

      @Override
      public SqlConnectOptions downcast(SqlConnectOptions connectOptions) {
        return connectOptions;
      }
    };
  }

  @Test
  public void testSimple() {
    DriverBase<SqlConnectOptions> driver = createDriver(null, null);

    Vertx vertx = Vertx.vertx();

    try {
      Pool pool = driver.createPool(vertx, () -> Future.succeededFuture(new SqlConnectOptions()), new PoolOptions(), new NetClientOptions(), null);

      Future<RowSet<Row>> res = pool.withConnection(conn -> conn.query("Julien").execute());

      RowSet<Row> rowset = res.await();
      RowIterator<Row> iterator = rowset.iterator();
      assertTrue(iterator.hasNext());
      Row row = iterator.next();
      assertEquals(1, row.size());
      assertEquals("Hello Julien", row.getString(0));
      assertFalse(iterator.hasNext());
    } finally {
      vertx.close().await();
    }
  }

  @Test
  public void testAfterAcquireFailureReleasesConnection() {
    AtomicBoolean shouldFail = new AtomicBoolean(true);
    AtomicInteger beforeRecycleCount = new AtomicInteger();
    RuntimeException hookError = new RuntimeException("afterAcquire failed");

    DriverBase<SqlConnectOptions> driver = createDriver(
      conn -> {
        if (shouldFail.get()) {
          return Future.failedFuture(hookError);
        }
        return Future.succeededFuture();
      },
      conn -> {
        beforeRecycleCount.incrementAndGet();
        return Future.succeededFuture();
      });

    Vertx vertx = Vertx.vertx();

    try {
      Pool pool = driver.createPool(vertx, () -> Future.succeededFuture(new SqlConnectOptions()),
        new PoolOptions().setMaxSize(1), new NetClientOptions(), null);

      try {
        pool.getConnection().await();
        fail("Should have failed");
      } catch (Exception e) {
        assertEquals(hookError, e);
      }

      shouldFail.set(false);
      SqlConnection conn = pool.getConnection().await();
      assertNotNull(conn);
      conn.close().await();
      assertEquals(1, beforeRecycleCount.get());
    } finally {
      vertx.close().await();
    }
  }

  private Vertx testVertx;

  @After
  public void tearDown(TestContext ctx) {
    if (testVertx != null) {
      testVertx.close().onComplete(ctx.asyncAssertSuccess());
    }
  }

  private Pool createSingleConnectionPool(DriverBase<SqlConnectOptions> driver) {
    testVertx = Vertx.vertx();
    return driver.createPool(testVertx, () -> Future.succeededFuture(new SqlConnectOptions()),
      new PoolOptions().setMaxSize(1), new NetClientOptions(), null);
  }

  private enum RecycleFailure {
    FAILED_FUTURE, THROW, CLOSED
  }

  @Test
  public void testBeforeRecycleFailure(TestContext ctx) {
    checkRecycleFailure(ctx, RecycleFailure.FAILED_FUTURE);
  }

  @Test
  public void testBeforeRecycleThrows(TestContext ctx) {
    checkRecycleFailure(ctx, RecycleFailure.THROW);
  }

  @Test
  public void testClosedDuringRecycle(TestContext ctx) {
    checkRecycleFailure(ctx, RecycleFailure.CLOSED);
  }

  @Test
  public void testPoolCloseDuringFailedRecycle(TestContext ctx) {
    checkPoolCloseDuringRecycle(ctx, false);
  }

  @Test
  public void testFailedRecycleWaitsForPhysicalClose(TestContext ctx) {
    checkPoolCloseDuringRecycle(ctx, true);
  }

  private void checkPoolCloseDuringRecycle(TestContext ctx, boolean pendingClose) {
    Promise<Void> started = Promise.promise();
    Promise<Void> recycle = Promise.promise();
    RuntimeException failure = new RuntimeException("beforeRecycle");
    AtomicInteger closes = new AtomicInteger();
    Promise<Void> closeStarted = Promise.promise();
    Promise<Void> physicalClose = Promise.promise();
    Connection physical = fakeConnection(context -> {}, promise -> {
      closes.incrementAndGet();
      physicalClose.future().onComplete(promise);
      closeStarted.tryComplete();
    }, null);
    DriverBase<SqlConnectOptions> driver = createDriver(
      context -> Future.succeededFuture(physical),
      conn -> Future.succeededFuture(),
      conn -> {
        started.complete();
        return recycle.future();
      });
    Pool pool = createSingleConnectionPool(driver);
    pool.getConnection().compose(conn -> {
      Future<Void> closing = conn.close();
      Future<Void> shutdown = started.future().compose(v -> pool.close());
      return closeStarted.future().compose(v -> {
        if (pendingClose) {
          recycle.fail(failure);
          ctx.assertFalse(closing.isComplete());
          ctx.assertFalse(shutdown.isComplete());
        }
        physicalClose.complete();
        return shutdown;
      }).compose(v -> {
        if (!pendingClose) {
          recycle.fail(failure);
        }
        return closing;
      });
    }).onComplete(ctx.asyncAssertFailure(err -> {
      ctx.assertEquals(failure, err);
      ctx.assertEquals(1, closes.get());
    }));
  }

  @Test
  public void testDiscardKeepsSlotUntilPhysicalClose(TestContext ctx) {
    RuntimeException failure = new RuntimeException("beforeRecycle");
    Promise<Void> closeStarted = Promise.promise();
    Promise<Void> physicalClose = Promise.promise();
    AtomicInteger connections = new AtomicInteger();
    Connection first = fakeConnection(context -> {}, promise -> {
      physicalClose.future().onComplete(promise);
      closeStarted.complete();
    }, null);
    DriverBase<SqlConnectOptions> driver = createDriver(
      context -> Future.succeededFuture(connections.getAndIncrement() == 0 ? first : fakeConnection()),
      conn -> Future.succeededFuture(),
      conn -> conn == first ? Future.failedFuture(failure) : Future.succeededFuture());
    Pool pool = createSingleConnectionPool(driver);
    pool.query("first").execute().onComplete(ctx.asyncAssertFailure(err -> ctx.assertEquals(failure, err)));
    closeStarted.future().compose(v -> {
      ctx.assertEquals(1, pool.size());
      Future<RowSet<Row>> next = pool.query("second").execute();
      testVertx.runOnContext(ignored -> {
        ctx.assertEquals(1, connections.get());
        physicalClose.complete();
      });
      return next;
    }).eventually(pool::close).onComplete(ctx.asyncAssertSuccess(rows -> {
      ctx.assertEquals(2, connections.get());
      ctx.assertEquals("Hello second", rows.iterator().next().getString(0));
    }));
  }

  @Test
  public void testPoolCloseAfterDiscard(TestContext ctx) {
    Promise<Void> started = Promise.promise();
    Promise<Void> physicalClose = Promise.promise();
    RuntimeException cleanupFailure = new RuntimeException("beforeRecycle");
    RuntimeException closeFailure = new RuntimeException("physical close");
    Connection physical = fakeConnection(context -> {}, promise -> {
      physicalClose.future().onComplete(promise);
      started.complete();
    }, null);
    DriverBase<SqlConnectOptions> driver = createDriver(
      context -> Future.succeededFuture(physical),
      conn -> Future.succeededFuture(),
      conn -> Future.failedFuture(cleanupFailure));
    Pool pool = createSingleConnectionPool(driver);
    pool.getConnection().compose(SqlConnection::close).onComplete(ctx.asyncAssertFailure(err -> {
      ctx.assertEquals(cleanupFailure, err);
      ctx.assertEquals(1, err.getSuppressed().length);
      ctx.assertEquals(closeFailure, err.getSuppressed()[0]);
    }));
    started.future().compose(v -> {
      Future<Void> shutdown = pool.close();
      testVertx.runOnContext(ignored -> physicalClose.fail(closeFailure));
      return shutdown;
    }).onComplete(ctx.asyncAssertFailure(err -> ctx.assertEquals(closeFailure, err)));
  }

  @Test
  public void testBeforeRecycleContextAfterForeignCompletion(TestContext ctx) {
    AtomicReference<Context> acquired = new AtomicReference<>();
    AtomicReference<Context> recycled = new AtomicReference<>();
    Connection physical = fakeConnection(context -> {}, () -> {}, (cmd, handler) -> {
      // The SPI allows the command to complete on a thread with no Vert.x context.
      Vertx.currentContext().runOnContext(v -> new Thread(() -> handler.succeed(true)).start());
    });
    DriverBase<SqlConnectOptions> driver = createDriver(
      context -> Future.succeededFuture(physical),
      conn -> {
        acquired.set(Vertx.currentContext());
        return acquired.get().executeBlocking(() -> null);
      },
      conn -> {
        recycled.set(Vertx.currentContext());
        return Future.succeededFuture();
      });
    Pool pool = createSingleConnectionPool(driver);
    pool.query("test").execute().eventually(pool::close).onComplete(ctx.asyncAssertSuccess(rows -> {
      ctx.assertNotNull(acquired.get());
      ctx.assertEquals(acquired.get(), recycled.get());
    }));
  }

  @Test
  public void testPoolQueryRecycleFailure(TestContext ctx) {
    checkPoolQueryRecycleFailure(ctx, null, null);
  }

  @Test
  public void testPoolQueryAndRecycleFailure(TestContext ctx) {
    RuntimeException failure = new RuntimeException("query");
    checkPoolQueryRecycleFailure(ctx, failure, (cmd, handler) -> handler.fail(failure));
  }

  @Test
  public void testRowAndRecycleFailure(TestContext ctx) {
    RuntimeException failure = new RuntimeException("row");
    checkPoolQueryRecycleFailure(ctx, failure, (cmd, handler) -> {
      cmd.resultHandler().handleResult(0, 0, null, null, failure);
      handler.succeed(true);
    });
  }

  private void checkPoolQueryRecycleFailure(TestContext ctx, Throwable queryFailure, QueryAction query) {
    RuntimeException failure = new RuntimeException("beforeRecycle");
    AtomicInteger connections = new AtomicInteger();
    AtomicInteger closes = new AtomicInteger();
    Connection first = fakeConnection(context -> {}, closes::incrementAndGet, query);
    DriverBase<SqlConnectOptions> driver = createDriver(
      context -> Future.succeededFuture(connections.getAndIncrement() == 0 ? first : fakeConnection()),
      conn -> Future.succeededFuture(),
      conn -> conn == first ? Future.failedFuture(failure) : Future.succeededFuture());
    Pool pool = createSingleConnectionPool(driver);
    pool.query("first").execute().transform(result -> {
      if (queryFailure == null) {
        ctx.assertEquals(failure, result.cause());
      } else {
        ctx.assertEquals(queryFailure, result.cause());
        ctx.assertEquals(1, queryFailure.getSuppressed().length);
        ctx.assertEquals(failure, queryFailure.getSuppressed()[0]);
      }
      ctx.assertEquals(1, closes.get());
      return pool.query("second").execute();
    }).map(rows -> {
      ctx.assertEquals(2, connections.get());
      return rows;
    }).eventually(pool::close).onComplete(ctx.asyncAssertSuccess());
  }

  private void checkRecycleFailure(TestContext ctx, RecycleFailure mode) {
    RuntimeException failure = new RuntimeException("beforeRecycle");
    AtomicInteger connections = new AtomicInteger();
    AtomicInteger closes = new AtomicInteger();
    AtomicReference<ConnectionContext> firstContext = new AtomicReference<>();
    Connection first = fakeConnection(firstContext::set, closes::incrementAndGet, null);
    DriverBase<SqlConnectOptions> driver = createDriver(
      context -> Future.succeededFuture(connections.getAndIncrement() == 0 ? first : fakeConnection()),
      conn -> Future.succeededFuture(),
      conn -> {
        if (conn != first) {
          return Future.succeededFuture();
        }
        if (mode == RecycleFailure.THROW) {
          throw failure;
        }
        if (mode == RecycleFailure.CLOSED) {
          firstContext.get().handleClosed();
        }
        return Future.failedFuture(failure);
      });
    Pool pool = createSingleConnectionPool(driver);
    pool.getConnection().compose(conn -> conn.close().transform(result -> {
      ctx.assertEquals(failure, result.cause());
      ctx.assertEquals(mode == RecycleFailure.CLOSED ? 0 : 1, closes.get());
      return pool.getConnection();
    })).compose(next -> {
      ctx.assertEquals(2, connections.get());
      if (mode != RecycleFailure.CLOSED) {
        firstContext.get().handleClosed();
      }
      return next.query("test").execute().compose(rows -> next.close());
    }).compose(v -> pool.getConnection()).compose(reused -> {
      ctx.assertEquals(2, connections.get());
      ctx.assertEquals(mode == RecycleFailure.CLOSED ? 0 : 1, closes.get());
      return reused.close();
    }).eventually(pool::close).onComplete(ctx.asyncAssertSuccess());
  }

  @Test
  public void testConnectFailureCancelsPoolConnectionTimeout() throws Exception {
    RuntimeException connectError = new RuntimeException("connect failed");
    DriverBase<SqlConnectOptions> driver = createDriver(context -> Future.failedFuture(connectError), null, null);

    Vertx vertx = Vertx.vertx();

    try {
      PoolInternal pool = driver.newPool(vertx, () -> Future.succeededFuture(new SqlConnectOptions()),
        new PoolOptions().setMaxSize(1).setConnectionTimeout(1000).setConnectionTimeoutUnit(MILLISECONDS), new NetClientOptions(), null);

      List<Throwable> failures = new CopyOnWriteArrayList<>();
      CountDownLatch latch = new CountDownLatch(1);
      // The public query path completes its promise with tryFail, which hides a double completion
      ((CommandScheduler) pool).schedule(new CommandBase<Void>() {}, (res, err) -> {
        failures.add(err);
        latch.countDown();
      });
      assertTrue(latch.await(10, SECONDS));

      // Let the connection timeout elapse
      Thread.sleep(1500);
      assertEquals(Collections.singletonList(connectError), failures);
    } finally {
      vertx.close().await();
    }
  }

  @Test
  public void testConnectFailureAfterPoolConnectionTimeout() throws Exception {
    RuntimeException connectError = new RuntimeException("connect failed");
    Promise<Connection> connectPromise = Promise.promise();
    AtomicReference<Context> connectContext = new AtomicReference<>();
    DriverBase<SqlConnectOptions> driver = createDriver(context -> {
      connectContext.set(context);
      return connectPromise.future();
    }, null, null);

    Vertx vertx = Vertx.vertx();

    try {
      PoolInternal pool = driver.newPool(vertx, () -> Future.succeededFuture(new SqlConnectOptions()),
        new PoolOptions().setMaxSize(1).setConnectionTimeout(100).setConnectionTimeoutUnit(MILLISECONDS), new NetClientOptions(), null);

      List<Throwable> failures = new CopyOnWriteArrayList<>();
      CountDownLatch latch = new CountDownLatch(1);
      // The public query path completes its promise with tryFail, which hides a double completion
      ((CommandScheduler) pool).schedule(new CommandBase<Void>() {}, (res, err) -> {
        failures.add(err);
        latch.countDown();
      });
      assertTrue(latch.await(10, SECONDS));
      assertEquals(1, failures.size());
      assertEquals("Timeout waiting for connection", failures.get(0).getMessage());

      connectContext.get().runOnContext(v -> connectPromise.fail(connectError));
      Thread.sleep(300);
      assertEquals(1, failures.size());
    } finally {
      vertx.close().await();
    }
  }

  @Test
  public void testPoolQueryTimeoutLeavesWaitQueue() throws Exception {
    DriverBase<SqlConnectOptions> driver = createDriver(null, null);

    Vertx vertx = Vertx.vertx();

    try {
      Pool pool = driver.createPool(vertx, () -> Future.succeededFuture(new SqlConnectOptions()),
        new PoolOptions()
          .setMaxSize(1)
          .setMaxWaitQueueSize(1)
          .setConnectionTimeout(500)
          .setConnectionTimeoutUnit(MILLISECONDS), new NetClientOptions(), null);

      SqlConnection conn = pool.getConnection().await();

      try {
        pool.query("one").execute().await();
        fail("Should have timed out");
      } catch (Exception e) {
        assertEquals("Timeout waiting for connection", e.getMessage());
      }

      // The timed out query no longer takes the single slot of the wait queue
      Future<RowSet<Row>> second = pool.query("two").execute();
      Thread.sleep(100);
      conn.close().await();
      assertEquals("Hello two", second.await().iterator().next().getString(0));
    } finally {
      vertx.close().await();
    }
  }
}

/*
 * Copyright (c) 2011-2022 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */

package io.vertx.sqlclient.impl.pool;

import io.netty.channel.EventLoop;
import io.vertx.core.*;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.PromiseInternal;
import io.vertx.core.internal.VertxInternal;
import io.vertx.core.internal.net.NetSocketInternal;
import io.vertx.core.internal.pool.*;
import io.vertx.core.net.SocketAddress;
import io.vertx.core.spi.metrics.ClientMetrics;
import io.vertx.core.spi.metrics.PoolMetrics;
import io.vertx.core.spi.tracing.VertxTracer;
import io.vertx.core.tracing.TracingPolicy;
import io.vertx.sqlclient.SqlConnectOptions;
import io.vertx.sqlclient.impl.tracing.QueryReporter;
import io.vertx.sqlclient.spi.DatabaseMetadata;
import io.vertx.sqlclient.spi.connection.Connection;
import io.vertx.sqlclient.spi.connection.ConnectionContext;
import io.vertx.sqlclient.spi.connection.ConnectionFactory;
import io.vertx.sqlclient.spi.protocol.CommandBase;
import io.vertx.sqlclient.spi.protocol.QueryCommandBase;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Todo :
 *
 * - for per statement pooling, have several physical connection and use the less busy one to avoid head of line blocking effect
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class SqlConnectionPool {

  private static final Object NO_METRICS = new Object();

  private final Function<Context, Future<Connection>> connectionProvider;
  private final ConnectionFactory<?> connectionFactory;
  private final VertxInternal vertx;
  private final PoolMetrics metrics;
  private final ConnectionPool<PooledConnection> pool;
  private final Handler<PooledConnection> hook;
  private final Function<Connection, Future<Void>> afterAcquire;
  private final Function<Connection, Future<Void>> beforeRecycle;
  private final boolean pipelined;
  private final long idleTimeout;
  private final long maxLifetime;
  private final int maxSize;

  // TODO : use connection provider with Connection instead of SqlConnection
  public <O extends SqlConnectOptions> SqlConnectionPool(Supplier<Future<O>> optionsProvider,
                           ConnectionFactory<O> connectionFactory,
                           PoolMetrics metrics,
                           Handler<PooledConnection> hook,
                           Function<Connection, Future<Void>> afterAcquire,
                           Function<Connection, Future<Void>> beforeRecycle,
                           VertxInternal vertx,
                           long idleTimeout,
                           long maxLifetime,
                           int maxSize,
                           boolean pipelined,
                           int maxWaitQueueSize,
                           int eventLoopSize) {
    if (maxSize < 1) {
      throw new IllegalArgumentException("Pool max size must be > 0");
    }
    if (afterAcquire != null && beforeRecycle == null) {
      throw new IllegalArgumentException("afterAcquire and beforeRecycle hooks must be both not null");
    }
    this.pool = DefaultConnectionPool.builder(connector)
      .withMaxSizes(new int[]{maxSize})
      .withMaxWaiters(maxWaitQueueSize)
      .withConnectionChecker(conn -> !conn.shouldEvict(System.currentTimeMillis()))
      .build();
    this.connectionFactory = connectionFactory;
    this.metrics = metrics;
    this.vertx = vertx;
    this.pipelined = pipelined;
    this.idleTimeout = idleTimeout;
    this.maxLifetime = maxLifetime;
    this.maxSize = maxSize;
    this.hook = hook;
    this.connectionProvider = context -> connectionFactory.connect(context, optionsProvider.get());
    this.afterAcquire = afterAcquire;
    this.beforeRecycle = beforeRecycle;

    if (eventLoopSize > 0) {
      EventLoop[] loops = new EventLoop[eventLoopSize];
      for (int i = 0; i < eventLoopSize; i++) {
        loops[i] = vertx.nettyEventLoopGroup().next();
      }
      pool.contextProvider(new Function<>() {
        int idx = 0;

        @Override
        public ContextInternal apply(ContextInternal contextInternal) {
          EventLoop loop = loops[idx++];
          if (idx == loops.length) {
            idx = 0;
          }
          return vertx.contextBuilder().withEventLoop(loop).build();
        }
      });
    } else {
      pool.contextProvider(ctx -> ctx.owner().contextBuilder().withEventLoop(ctx.nettyEventLoop()).build());
    }
  }

  private final PoolConnector<PooledConnection> connector = new PoolConnector<>() {
    @Override
    public Future<ConnectResult<PooledConnection>> connect(ContextInternal context, Listener listener) {
      Future<Connection> future = connectionProvider.apply(context);
      return future.compose(conn -> {
        if (conn.isValid()) {
          PooledConnection pooled = new PooledConnection(connectionFactory, conn, listener);
          conn.init(pooled);
          if (hook != null) {
            Promise<ConnectResult<PooledConnection>> p = Promise.promise();
            pooled.poolCallback = p;
            hook.handle(pooled);
            return p.future();
          } else {
            return Future.succeededFuture(new ConnectResult<>(pooled, pipelined ? conn.pipeliningLimit() : 1, 0));
          }
        } else {
          return Future.failedFuture(NetSocketInternal.CLOSED_EXCEPTION);
        }
      });
    }

    public boolean isValid(PooledConnection connection) {
      // The pool relies on the connection checker configured in the builder
      throw new UnsupportedOperationException();
    }

    @Override
    public void close(PooledConnection connection) {
      connection.close(Promise.promise());
    }
  };

  public int available() {
    return maxSize - pool.size();
  }

  public int size() {
    return pool.size();
  }

  /**
   * Check and perform the pool maintenance tasks: the pool evicts and closes the stale connections and
   * times out the expired waiters.
   */
  public void refresh() {
    pool.refresh();
  }

  private Object enqueueMetric() {
    if (metrics != null) {
      try {
        return metrics.enqueue();
      } catch (Exception e) {
        // Log
      }
    }
    return NO_METRICS;
  }

  private void dequeueMetric(Object metric) {
    if (metrics != null && metric != NO_METRICS) {
      try {
        metrics.dequeue(metric);
      } catch (Exception e) {
        //
      }
    }
  }

  private Object beginMetric() {
    if (metrics != null) {
      try {
        return metrics.begin();
      } catch (Exception e) {
        //
      }
    }
    return NO_METRICS;
  }

  private void endMetric(Object metric) {
    if (metrics != null && metric != NO_METRICS) {
      try {
        metrics.end(metric);
      } catch (Exception e) {
        //
      }
    }
  }

  private static final TimeoutException POOL_QUERY_TIMEOUT_EXCEPTION = new TimeoutException("Timeout waiting for connection") {
    @Override
    public synchronized Throwable fillInStackTrace() {
      return this;
    }
  };

  // TODO : try optimize without promise
  public <R> void execute(CommandBase<R> cmd, Completable<R> handler, long timeout) {
    ContextInternal context = vertx.getOrCreateContext();
    Promise<Lease<PooledConnection>> p = context.promise();
    // The pool settles an acquisition exactly once: either it delivers the outcome to the completable, or it
    // times out the waiter and signals the listener, handling the timed out acquisition is up to the borrower.
    // The queue metric is recorded when the pool signals the request effectively waits instead of on
    // submission: an acquisition satisfied immediately does not inflate the queue metric.
    class Listener implements PoolWaiter.Listener<PooledConnection> {

      private Object metric = NO_METRICS;

      @Override
      public void onEnqueue(PoolWaiter<PooledConnection> waiter) {
        metric = enqueueMetric();
      }

      @Override
      public void onDequeue(PoolWaiter<PooledConnection> waiter, boolean timedOut) {
        // The metric reported by the SPI can be any object, including null: NO_METRICS marks the absence of a
        // recorded metric
        Object m = metric;
        if (m != NO_METRICS) {
          metric = NO_METRICS;
          dequeueMetric(m);
        }
        if (timedOut) {
          handler.fail(POOL_QUERY_TIMEOUT_EXCEPTION);
        }
      }
    }
    Listener listener = new Listener();
    pool.acquire(context, listener, 0, timeout > 0 ? Duration.ofMillis(timeout) : null, p);
    p.future().compose(lease -> {
      PooledConnection pooled = lease.get();
      pooled.timerMetric = beginMetric();
      Future<R> future;
      if (afterAcquire != null) {
        Connection conn = pooled.conn;
        future = afterAcquire.apply(conn)
          .compose(v -> Future.<R>future(d -> pooled.schedule(cmd, d)))
          .eventually(() -> beforeRecycle.apply(conn));
      } else {
        PromiseInternal<R> pp = context.promise();
        pooled.schedule(cmd, pp);
        future = pp;
      }
      return future.andThen(ar -> {
        endMetric(pooled.timerMetric);
        pooled.refresh();
        lease.recycle();
      });
    }).onComplete(ar -> {
      if (ar.succeeded()) {
        handler.succeed(ar.result());
      } else {
        handler.fail(ar.cause());
      }
    });
  }

  public void acquire(ContextInternal context, long timeout, Promise<PooledConnection> handler) {
    class PoolRequest implements PoolWaiter.Listener<PooledConnection>, Completable<Lease<PooledConnection>> {

      private Object metric = NO_METRICS;

      @Override
      public void onEnqueue(PoolWaiter<PooledConnection> waiter) {
        metric = enqueueMetric();
      }

      @Override
      public void onDequeue(PoolWaiter<PooledConnection> waiter, boolean timedOut) {
        // The metric reported by the SPI can be any object, including null: NO_METRICS marks the absence of a
        // recorded metric
        Object m = metric;
        if (m != NO_METRICS) {
          metric = NO_METRICS;
          dequeueMetric(m);
        }
        if (timedOut) {
          handler.fail(POOL_QUERY_TIMEOUT_EXCEPTION);
        }
      }

      @Override
      public void complete(Lease<PooledConnection> lease, Throwable failure) {
        if (failure == null) {
          if (afterAcquire != null) {
            afterAcquire.apply(lease.get().conn).onComplete(ar2 -> {
              if (ar2.succeeded()) {
                handle(lease);
              } else {
                fail(lease, ar2.cause());
              }
            });
          } else {
            handle(lease);
          }
        } else {
          fail(null, failure);
        }
      }

      private void fail(Lease<PooledConnection> lease, Throwable cause) {
        if (lease != null) {
          lease.recycle();
        }
        handler.tryFail(cause);
      }

      private void handle(Lease<PooledConnection> lease) {
        PooledConnection pooled = lease.get();
        pooled.timerMetric = beginMetric();
        pooled.lease = lease;
        handler.succeed(pooled);
      }
    }
    PoolRequest request = new PoolRequest();
    pool.acquire(context, request, 0, timeout > 0 ? Duration.ofMillis(timeout) : null, request);
  }

  public Future<Void> close() {
    Promise<Void> promise = vertx.promise();
    pool.close((res, err) -> {
      if (err == null) {
        List<Future<Void>> results = res.stream()
          .map(connection -> connection
            .compose(pooled -> Future.<Void>future(p -> pooled.conn.close(pooled, p))))
          .collect(Collectors.toList());
        Future
          .join(results)
          .<Void>mapEmpty()
          .onComplete(promise);
      } else {
        promise.fail(err);
      }
    });
    return promise.future();
  }

  public class PooledConnection implements Connection, ConnectionContext {

    private final ConnectionFactory factory;
    private final Connection conn;
    private final PoolConnector.Listener listener;
    private ConnectionContext holder;
    private Promise<ConnectResult<PooledConnection>> poolCallback;
    private Lease<PooledConnection> lease;
    private Object timerMetric;
    public long idleEvictionTimestamp;
    public long lifetimeEvictionTimestamp;

    PooledConnection(ConnectionFactory factory, Connection conn, PoolConnector.Listener listener) {
      this.factory = factory;
      this.conn = conn;
      this.listener = listener;
      this.lifetimeEvictionTimestamp = maxLifetime > 0 ? System.currentTimeMillis() + maxLifetime : Long.MAX_VALUE;
      refresh();
    }

    @Override
    public ClientMetrics metrics() {
      return conn.metrics();
    }

    @Override
    public TracingPolicy tracingPolicy() {
      return conn.tracingPolicy();
    }

    @Override
    public String system() {
      return conn.system();
    }

    @Override
    public String database() {
      return conn.database();
    }

    @Override
    public String user() {
      return conn.user();
    }

    public ConnectionFactory factory() {
      return factory;
    }

    @Override
    public SocketAddress server() {
      return conn.server();
    }

    @Override
    public boolean isSsl() {
      return conn.isSsl();
    }

    @Override
    public boolean isValid() {
      return true;
    }

    @Override
    public int pipeliningLimit() {
      return conn.pipeliningLimit();
    }

    @Override
    public DatabaseMetadata databaseMetadata() {
      return conn.databaseMetadata();
    }

    @Override
    public <R> void schedule(CommandBase<R> cmd, Completable<R> handler) {
      ContextInternal context = vertx.getOrCreateContext();
      QueryReporter queryReporter;
      VertxTracer tracer = vertx.tracer();
      ClientMetrics metrics = conn.metrics();
      if (cmd instanceof QueryCommandBase && (tracer != null || metrics != null)) {
        queryReporter = new QueryReporter(tracer, metrics, context, (QueryCommandBase<?>) cmd, conn);
        queryReporter.before();
      } else {
        queryReporter = null;
      }
      if (queryReporter != null) {
        Completable<R> ori = handler;
        handler = (res, err) -> {
          queryReporter.after(res, err);
          ori.complete(res, err);
        };
      }
      conn.schedule(cmd, handler);
    }


    /**
     * Close the underlying connection
     */
    private void close(Promise<Void> promise) {
      conn.close(this, promise);
    }

    private void refresh() {
      this.idleEvictionTimestamp = idleTimeout > 0 ? System.currentTimeMillis() + idleTimeout : Long.MAX_VALUE;
    }

    @Override
    public void init(ConnectionContext context) {
      if (this.holder != null) {
        throw new IllegalStateException();
      }
      this.holder = context;
    }

    @Override
    public void close(ConnectionContext holder, Completable<Void> promise) {
      doClose(holder, promise);
    }

    private void doClose(ConnectionContext holder, Completable<Void> promise) {
      if (holder != this.holder) {
        String msg;
        if (this.holder == null) {
          msg = "Connection released twice";
        } else {
          msg = "Connection released by " + holder + " owned by " + this.holder;
        }
        // Log it ?
        promise.fail(msg);
      } else {
        this.holder = null;
        Promise<ConnectResult<PooledConnection>> resultHandler = poolCallback;
        if (resultHandler != null) {
          poolCallback = null;
          promise.succeed();
          resultHandler.complete(new ConnectResult<>(this, pipelined ? conn.pipeliningLimit() : 1, 0));
          return;
        }
        if (beforeRecycle == null) {
          cleanup(promise);
        } else {
          beforeRecycle.apply(lease.get().conn).onComplete(ar -> cleanup(promise));
        }
      }
    }

    private void cleanup(Completable<Void> promise) {
      endMetric(timerMetric);
      Lease<PooledConnection> l = this.lease;
      this.lease = null;
      refresh();
      l.recycle();
      promise.succeed();
    }

    @Override
    public void handleClosed() {
      if (holder != null) {
        holder.handleClosed();
      }
      Promise<ConnectResult<PooledConnection>> resultHandler = poolCallback;
      if (resultHandler != null) {
        poolCallback = null;
        resultHandler.fail(NetSocketInternal.CLOSED_EXCEPTION);
      }
      listener.onRemove();
    }

    @Override
    public void handleEvent(Object event) {
      if (holder != null) {
        holder.handleEvent(event);
      }
    }

    @Override
    public void handleException(Throwable failure) {
      if (holder != null) {
        holder.handleException(failure);
      }
    }

    @Override
    public Connection unwrap() {
      return conn;
    }

    private boolean hasIdleExpired(long now) {
      return idleEvictionTimestamp < now;
    }

    private boolean hasLifetimeExpired(long now) {
      return lifetimeEvictionTimestamp < now;
    }

    private boolean shouldEvict(long now) {
      return hasIdleExpired(now) || hasLifetimeExpired(now);
    }

  }
}

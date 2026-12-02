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

package io.vertx.sqlclient.impl.pool;

import io.vertx.core.Completable;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.pool.Lease;
import io.vertx.core.internal.pool.PoolWaiter;
import io.vertx.sqlclient.impl.pool.SqlConnectionPool.PooledConnection;

import java.util.concurrent.TimeoutException;

/**
 * A connection acquisition request: the pool waiter listener and the completable handed over to the pool,
 * shared by the acquisition paths so a fix on one path cannot be missed on the other.
 *
 * <p>The pool settles an acquisition exactly once: either it delivers the outcome to {@link #complete}, or
 * it times out the waiter and signals {@link #onDequeue}, handling the timed out acquisition is up to the
 * borrower. The queue metric is recorded when the pool signals the request effectively waits instead of on
 * submission: an acquisition satisfied immediately does not inflate the queue metric.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
abstract class PoolRequest implements PoolWaiter.Listener<PooledConnection>, Completable<Lease<PooledConnection>> {

  private static final TimeoutException POOL_QUERY_TIMEOUT_EXCEPTION = new TimeoutException("Timeout waiting for connection") {
    @Override
    public synchronized Throwable fillInStackTrace() {
      return this;
    }
  };

  final SqlConnectionPool pool;
  final ContextInternal context;
  private Object metric = SqlConnectionPool.NO_METRICS;

  PoolRequest(SqlConnectionPool pool, ContextInternal context) {
    this.pool = pool;
    this.context = context;
  }

  @Override
  public final void onEnqueue(PoolWaiter<PooledConnection> waiter) {
    metric = pool.enqueueMetric();
  }

  @Override
  public final void onDequeue(PoolWaiter<PooledConnection> waiter, boolean timedOut) {
    // The metric reported by the SPI can be any object, including null: NO_METRICS marks the absence of a
    // recorded metric
    Object m = metric;
    if (m != SqlConnectionPool.NO_METRICS) {
      metric = SqlConnectionPool.NO_METRICS;
      pool.dequeueMetric(m);
    }
    if (timedOut) {
      handleFailure(POOL_QUERY_TIMEOUT_EXCEPTION);
    }
  }

  @Override
  public final void complete(Lease<PooledConnection> lease, Throwable failure) {
    if (failure == null) {
      handleSuccess(lease);
    } else {
      handleFailure(failure);
    }
  }

  /**
   * Hand the acquired {@code lease} over to the requester, which becomes responsible for recycling it.
   */
  abstract void handleSuccess(Lease<PooledConnection> lease);

  /**
   * Fail the request, the pool rejected it, could not connect or timed it out.
   */
  abstract void handleFailure(Throwable failure);
}

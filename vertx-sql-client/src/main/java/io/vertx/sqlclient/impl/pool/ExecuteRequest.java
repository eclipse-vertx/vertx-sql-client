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
import io.vertx.core.Future;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.PromiseInternal;
import io.vertx.core.internal.pool.Lease;
import io.vertx.sqlclient.impl.QueryResultBuilder;
import io.vertx.sqlclient.impl.pool.SqlConnectionPool.PooledConnection;
import io.vertx.sqlclient.spi.protocol.CommandBase;

/**
 * The acquisition request of a pooled query: borrow a connection, schedule the command on it and give the
 * connection back to the pool.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
class ExecuteRequest<R> extends PoolRequest {

  private final CommandBase<R> cmd;
  private final Completable<R> handler;

  ExecuteRequest(SqlConnectionPool pool, ContextInternal context, CommandBase<R> cmd, Completable<R> handler) {
    super(pool, context);
    this.cmd = cmd;
    this.handler = handler;
  }

  @Override
  void handleSuccess(Lease<PooledConnection> lease) {
    // The pool delivers the lease on the context of the connection: emit on the context of the requester,
    // like the command outcome
    context.emit(lease, this::processSuccess);
  }

  private void processSuccess(Lease<PooledConnection> lease) {
    PooledConnection pooled = lease.get();
    Object metric = pool.beginMetric();
    Future<R> future;
    if (pool.afterAcquire != null) {
      try {
        future = pool.afterAcquire.apply(pooled.conn)
          .compose(v -> Future.<R>future(d -> pooled.schedule(cmd, d)));
      } catch (Throwable t) {
        future = context.failedFuture(t);
      }
    } else {
      PromiseInternal<R> pp = context.promise();
      pooled.schedule(cmd, pp);
      future = pp;
    }
    future.onComplete((res, err) -> pooled.cleanup(lease, metric, (v, failure) -> {
      if (failure == null) {
        handler.complete(res, err);
      } else {
        failAfterRecycle(err, failure);
      }
    }));
  }

  private void failAfterRecycle(Throwable queryFailure, Throwable cleanupFailure) {
    // A successful command can still have reported a row decoding failure.
    if (queryFailure == null && handler instanceof QueryResultBuilder<?, ?, ?>) {
      queryFailure = ((QueryResultBuilder<?, ?, ?>) handler).failure();
    }
    if (queryFailure == null) {
      handler.fail(cleanupFailure);
    } else {
      if (queryFailure != cleanupFailure) {
        queryFailure.addSuppressed(cleanupFailure);
      }
      handler.fail(queryFailure);
    }
  }

  @Override
  void handleFailure(Throwable failure) {
    context.emit(failure, handler::fail);
  }
}

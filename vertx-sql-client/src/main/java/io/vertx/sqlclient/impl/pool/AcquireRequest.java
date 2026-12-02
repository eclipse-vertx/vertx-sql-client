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

import io.vertx.core.Promise;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.pool.Lease;
import io.vertx.sqlclient.impl.pool.SqlConnectionPool.PooledConnection;

/**
 * The acquisition request of a pooled connection: the borrowed connection is handed over to the requester,
 * which gives it back to the pool when it closes it.
 *
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
class AcquireRequest extends PoolRequest {

  private final Promise<PooledConnection> handler;

  AcquireRequest(SqlConnectionPool pool, ContextInternal context, Promise<PooledConnection> handler) {
    super(pool, context);
    this.handler = handler;
  }

  @Override
  void handleSuccess(Lease<PooledConnection> lease) {
    if (pool.afterAcquire != null) {
      pool.afterAcquire.apply(lease.get().conn).onComplete((v, err) -> {
        if (err == null) {
          handleConnection(lease);
        } else {
          lease.recycle();
          handler.tryFail(err);
        }
      });
    } else {
      handleConnection(lease);
    }
  }

  private void handleConnection(Lease<PooledConnection> lease) {
    PooledConnection pooled = lease.get();
    pooled.timerMetric = pool.beginMetric();
    // The lease is recycled when the connection is given back to the pool, see PooledConnection#cleanup
    pooled.lease = lease;
    handler.succeed(pooled);
  }

  @Override
  void handleFailure(Throwable failure) {
    handler.tryFail(failure);
  }
}

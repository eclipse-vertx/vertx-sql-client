/*
 * Copyright (c) 2011-2020 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package io.vertx.pgclient.impl.codec;

import io.vertx.core.VertxException;
import io.vertx.sqlclient.internal.TupleBase;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

interface ParamExtractor<T> {

  static String extractUnknownType(TupleBase tuple, int pos) {
    Object value = tuple.getValue(pos);
    if (value instanceof Object[]) {
      String[] strings = tuple.getArrayOfStrings(pos);
      return Arrays.stream(strings).collect(Collectors.joining(",", "{", "}"));
    } else {
      return tuple.getString(pos);
    }
  }

  T get(TupleBase tuple, int idx);

  static Object prepareUnknown(Object value) {
    return String.valueOf(value);
  }

  static Object prepareHstore(Object value) {
    for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
      if (!(entry.getKey() instanceof String) || (entry.getValue() != null && !(entry.getValue() instanceof String))) {
        throw new VertxException("The keys of an hstore value must be non-null strings and its values must be strings or null: " + entry, true);
      }
    }
    return value;
  }

  static Object prepareNumeric(Object value) {
    assert value instanceof Number;
    return value.toString();
  }
}

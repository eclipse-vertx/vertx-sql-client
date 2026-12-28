/*
 * Copyright (C) 2017 Julien Viet
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package io.vertx.mysqlclient.impl.codec;

import io.vertx.core.VertxException;
import io.vertx.mysqlclient.impl.MySQLParamDesc;
import io.vertx.mysqlclient.impl.MySQLRowDescriptor;
import io.vertx.mysqlclient.impl.datatype.DataType;
import io.vertx.mysqlclient.impl.datatype.DataTypeCodec;
import io.vertx.sqlclient.Tuple;
import io.vertx.sqlclient.impl.ErrorMessageFactory;
import io.vertx.sqlclient.internal.PreparedStatement;
import io.vertx.sqlclient.internal.TupleBase;

import java.util.Arrays;

public class MySQLPreparedStatement implements PreparedStatement {

  final long statementId;
  final String sql;
  final MySQLParamDesc paramDesc;
  final boolean closeAfterUsage;

  private final DataType[] bindingTypes;

  // The server may reject an execution before it reads the types it carries, so they can only be omitted
  // once it accepted an execution sent with the current ones. They are versioned, since when pipelining,
  // a response can be about previous ones.
  private long typesVersion;
  private long acceptedTypesVersion;

  boolean isCursorOpen;
  MySQLRowDescriptor cursorRowDescriptor;

  MySQLPreparedStatement(String sql, long statementId, MySQLParamDesc paramDesc, boolean closeAfterUsage) {
    this.statementId = statementId;
    this.paramDesc = paramDesc;
    this.sql = sql;
    this.closeAfterUsage = closeAfterUsage;

    this.bindingTypes = new DataType[paramDesc.paramDefinitions().length];
    // init param bindings
    cleanBindings();
  }

  @Override
  public MySQLRowDescriptor rowDesc() {
    throw new UnsupportedOperationException("The client should use the column definitions provided by execute or fetch response instead of prepare response");
  }

  @Override
  public String sql() {
    return sql;
  }

  @Override
  public TupleBase prepare(TupleBase values) {
    int numberOfParameters = values.size();
    int paramDescLength = paramDesc.paramDefinitions().length;
    if (numberOfParameters != paramDescLength) {
      throw new VertxException(ErrorMessageFactory.buildWhenArgumentsLengthNotMatched(paramDescLength, numberOfParameters), true);
    } else {
      return values;
    }
  }

  boolean sendTypesToServer() {
    return acceptedTypesVersion != typesVersion;
  }

  DataType[] bindingTypes() {
    return bindingTypes;
  }

  /**
   * @return the version of the current types, incremented when they change or must be sent again
   */
  long typesVersion() {
    return typesVersion;
  }

  /**
   * The server accepted an execution sent with this version of the types: it knows them.
   */
  void typesAccepted(long version) {
    acceptedTypesVersion = version;
  }

  void cleanBindings() {
    typesVersion++; // the types must be sent
    Arrays.fill(bindingTypes, DataType.UNBIND);
  }

  public String bindParameters(Tuple params) {
    int numberOfParameters = params.size();
    int paramDescLength = paramDesc.paramDefinitions().length;
    if (numberOfParameters != paramDescLength) {
      return ErrorMessageFactory.buildWhenArgumentsLengthNotMatched(paramDescLength, numberOfParameters);
    }

    // binding the parameters
    boolean reboundParameters = false;
    for (int i = 0; i < params.size(); i++) {
      Object value = params.getValue(i);
      DataType dataType = DataTypeCodec.inferDataTypeByEncodingValue(value);
      DataType paramDataType = bindingTypes[i];
      if (paramDataType != dataType) {
        bindingTypes[i] = dataType;
        reboundParameters = true;
      }
    }
    if (reboundParameters) {
      typesVersion++; // the types must be sent again
    }
    return null;
  }
}

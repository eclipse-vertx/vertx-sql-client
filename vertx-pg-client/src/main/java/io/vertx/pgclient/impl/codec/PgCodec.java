/*
 * Copyright (C) 2018 Julien Viet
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
package io.vertx.pgclient.impl.codec;

import io.netty.channel.CombinedChannelDuplexHandler;
import io.netty.util.collection.IntObjectHashMap;
import io.netty.util.collection.IntObjectMap;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;

public class PgCodec extends CombinedChannelDuplexHandler<PgDecoder, PgEncoder> {

  private final ArrayDeque<PgCommandMessage<?, ?>> inflight;
  private final PgDecoder decoder;
  private final PgEncoder encoder;

  // The pgvector OIDs are assigned when the extension is created, they are discovered per connection
  private final IntObjectMap<DataType> vectorDataTypesByOid = new IntObjectHashMap<>();
  private final Map<DataType, Integer> vectorOidsByDataType = new EnumMap<>(DataType.class);

  public PgCodec(boolean useLayer7Proxy) {
    inflight =  new ArrayDeque<>();
    decoder = new PgDecoder(this);
    encoder = new PgEncoder(useLayer7Proxy, this);
    init(decoder, encoder);
  }

  /**
   * Set the pgvector OIDs discovered for this connection.
   *
   * @param oidsByName the OIDs of the {@code vector}, {@code halfvec} and {@code sparsevec} types by type name
   */
  public void setVectorOids(Map<String, Integer> oidsByName) {
    registerVectorType(oidsByName, "vector", DataType.VECTOR);
    registerVectorType(oidsByName, "halfvec", DataType.HALFVEC);
    registerVectorType(oidsByName, "sparsevec", DataType.SPARSEVEC);
  }

  private void registerVectorType(Map<String, Integer> oidsByName, String name, DataType dataType) {
    Integer oid = oidsByName.get(name);
    if (oid != null) {
      vectorDataTypesByOid.put(oid, dataType);
      vectorOidsByDataType.put(dataType, oid);
    }
  }

  /**
   * Resolve the {@link DataType} of an OID reported by the server, taking the pgvector types of this connection into account.
   */
  DataType dataType(int oid) {
    DataType vectorDataType = vectorDataTypesByOid.get(oid);
    return vectorDataType != null ? vectorDataType : DataType.valueOf(oid);
  }

  /**
   * @return the OID of a pgvector data type on this connection, or {@code null} when the type is not available
   */
  Integer vectorOid(DataType dataType) {
    return vectorOidsByDataType.get(dataType);
  }

  void add(PgCommandMessage<?, ?> codec) {
    codec.decoder = decoder;
    inflight.add(codec);
  }

  PgCommandMessage<?, ?> peek() {
    return inflight.peek();
  }

  PgCommandMessage<?, ?> poll() {
    return inflight.poll();
  }
}

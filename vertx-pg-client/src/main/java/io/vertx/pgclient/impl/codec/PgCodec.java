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

import java.util.*;

public class PgCodec extends CombinedChannelDuplexHandler<PgDecoder, PgEncoder> {

  public static final String HSTORE_EXTENSION = "hstore";

  private final ArrayDeque<PgCommandMessage<?, ?>> inflight;
  private final PgDecoder decoder;
  private final PgEncoder encoder;
  private final IntObjectMap<DataType> extensionDataTypes = new IntObjectHashMap<>();
  private final Map<DataType, Integer> extensionOids = new EnumMap<>(DataType.class);

  public PgCodec(boolean useLayer7Proxy) {
    inflight =  new ArrayDeque<>();
    decoder = new PgDecoder(this);
    encoder = new PgEncoder(useLayer7Proxy, this);
    init(decoder, encoder);
  }

  public List<String> registerExtensionTypes(Collection<String> extensions, Map<String, Integer> oids) {
    List<String> missing = new ArrayList<>();
    for (DataType dataType : DataType.values()) {
      if (dataType.extension != null && extensions.contains(dataType.extension)) {
        String name = dataType.extension + "." + dataType.typeName;
        Integer oid = oids.get(name);
        if (oid != null) {
          extensionDataTypes.put(oid, dataType);
          extensionOids.put(dataType, oid);
        } else {
          missing.add(name);
        }
      }
    }
    return missing;
  }

  DataType dataType(int oid) {
    DataType dataType = extensionDataTypes.get(oid);
    return dataType != null ? dataType : DataType.valueOf(oid);
  }

  int oid(DataType dataType) {
    if (dataType.extension == null) {
      return dataType.id;
    }
    Integer oid = extensionOids.get(dataType);
    return oid != null ? oid : 0;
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

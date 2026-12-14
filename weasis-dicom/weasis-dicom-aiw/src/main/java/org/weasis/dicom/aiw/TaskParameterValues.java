/*
 * Copyright (c) 2026 Weasis Team and other contributors.
 *
 * This program and the accompanying materials are made available under the terms of the Eclipse
 * Public License 2.0 which is available at https://www.eclipse.org/legal/epl-2.0, or the Apache
 * License, Version 2.0 which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package org.weasis.dicom.aiw;

import jakarta.json.JsonArray;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.weasis.core.api.setting.Scope;
import org.weasis.core.api.util.DocumentStore;
import org.weasis.core.api.util.JsonUtil;
import org.weasis.core.api.util.LayeredDocument;
import org.weasis.dicom.aiw.UpsNodes.CatalogEntry;
import org.weasis.dicom.aiw.UpsNodes.Node;

/**
 * The values the user last chose for the parameters of a task, per server and task, in the document
 * {@code aiTaskValues.json} of the user, so that the next run of that task starts from them. A
 * value the catalog no longer offers is dropped for the default of its parameter.
 */
public final class TaskParameterValues {

  public static final String DOCUMENT = "aiTaskValues.json"; // NON-NLS
  private static final String ENTRIES = "tasks"; // NON-NLS
  private static final String VALUES = "values"; // NON-NLS

  private static final LayeredDocument STORE = new LayeredDocument(DOCUMENT, ENTRIES);
  private static boolean configured;

  private TaskParameterValues() {}

  private static synchronized LayeredDocument document() {
    if (!configured) {
      STORE.configure(Optional.empty(), DocumentStore.locate(Scope.USER, DOCUMENT));
      configured = true;
    }
    return STORE;
  }

  /** Uses another file, for tests; returns the file in force before. */
  static synchronized Path install(Path file) {
    Path previous = STORE.userFile();
    STORE.configure(Optional.empty(), file);
    configured = true;
    return previous;
  }

  /** Puts the document back on the file it used before a test install, for tests. */
  static synchronized void restore(Path previous) {
    STORE.configure(Optional.empty(), previous);
    configured = previous != null;
  }

  static String id(Node node, CatalogEntry entry) {
    return node.id()
        + "|" // NON-NLS
        + entry.code().getCodingSchemeDesignator()
        + ":"
        + entry.code().getCodeValue();
  }

  /**
   * The value of each parameter of the task, by {@link TaskParameter#key()}: the last one chosen
   * when the catalog still offers it, else the default.
   */
  public static Map<String, Object> recall(Node node, CatalogEntry entry) {
    JsonObject saved =
        document()
            .find(id(node, entry))
            .map(e -> e.json().getJsonObject(VALUES))
            .orElse(JsonValue.EMPTY_JSON_OBJECT);
    Map<String, Object> values = new LinkedHashMap<>();
    for (TaskParameter parameter : entry.parameters()) {
      values.put(parameter.key(), parameter.validOrDefault(fromJson(saved.get(parameter.key()))));
    }
    return values;
  }

  /** The default value of each parameter of the task, by {@link TaskParameter#key()}. */
  public static Map<String, Object> defaults(CatalogEntry entry) {
    Map<String, Object> values = new LinkedHashMap<>();
    entry.parameters().forEach(p -> values.put(p.key(), p.defaultValue()));
    return values;
  }

  /** Keeps the values chosen for the parameters of the task, for its next run. */
  public static void remember(Node node, CatalogEntry entry, Map<String, Object> values)
      throws IOException {
    if (entry.parameters().isEmpty() || node.id() == null) {
      return;
    }
    JsonObjectBuilder json = JsonUtil.createObjectBuilder();
    for (TaskParameter parameter : entry.parameters()) {
      Object value = values.get(parameter.key());
      if (value != null) {
        json.add(parameter.key(), toJson(value));
      }
    }
    document()
        .put(
            JsonUtil.createObjectBuilder()
                .add("id", id(node, entry)) // NON-NLS
                .add(VALUES, json)
                .build());
  }

  private static JsonValue toJson(Object value) {
    return switch (value) {
      case Boolean flag -> flag ? JsonValue.TRUE : JsonValue.FALSE;
      case Collection<?> list -> {
        JsonArrayBuilder array = JsonUtil.createArrayBuilder();
        list.forEach(v -> array.add(String.valueOf(v)));
        yield array.build();
      }
      default -> JsonUtil.createValue(String.valueOf(value));
    };
  }

  private static Object fromJson(JsonValue json) {
    if (json == null) {
      return null;
    }
    return switch (json) {
      case JsonString text -> text.getString();
      case JsonArray array -> {
        List<String> values = new ArrayList<>();
        array.forEach(v -> values.add(v instanceof JsonString s ? s.getString() : v.toString()));
        yield List.copyOf(values);
      }
      default ->
          json.getValueType() == JsonValue.ValueType.TRUE
              ? Boolean.TRUE
              : json.getValueType() == JsonValue.ValueType.FALSE ? Boolean.FALSE : null;
    };
  }
}

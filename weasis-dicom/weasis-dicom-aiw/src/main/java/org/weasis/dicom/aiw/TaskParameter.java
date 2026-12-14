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
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.dcm4che3.data.Code;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.weasis.core.api.util.JsonUtil;
import org.weasis.core.util.StringUtil;

/**
 * A parameter a task of the catalog offers, as the site declares it in {@code upsNodes.json}, and
 * how a value chosen for it becomes Content Items of the Scheduled Processing Parameters Sequence
 * (0074,1210):
 *
 * <ul>
 *   <li>{@code boolean}: two coded options, the first one for true and the second one for false;
 *       sent as one CODE item.
 *   <li>{@code choice}: one of the options; a coded option is sent as a CODE item, a text option as
 *       a TEXT item.
 *   <li>{@code list}: any of the options; one item per value checked, the name repeated, and no
 *       item at all when none is checked, which leaves the choice to the performer.
 * </ul>
 *
 * <pre>
 * {"value": "FAST", "scheme": "99SITE", "meaning": "Fast mode", "type": "boolean",
 *  "options": [{"value": "373066001", "scheme": "SCT", "meaning": "Yes"},
 *              {"value": "373067005", "scheme": "SCT", "meaning": "No"}]}
 * {"value": "ROIS", "scheme": "99SITE", "meaning": "ROI subset", "type": "list",
 *  "options": ["spleen", "liver"]}
 * </pre>
 *
 * @param name the parameter, as the Concept Name of its items
 * @param kind how a value is chosen
 * @param options the values it may take, in the order they are shown
 */
public record TaskParameter(Code name, Kind kind, List<Option> options) {

  private static final Logger LOGGER = LoggerFactory.getLogger(TaskParameter.class);

  /** How a value is chosen. */
  public enum Kind {
    BOOLEAN,
    CHOICE,
    LIST;

    String id() {
      return name().toLowerCase(Locale.ROOT);
    }

    static Optional<Kind> of(String id) {
      for (Kind kind : values()) {
        if (kind.id().equalsIgnoreCase(id)) {
          return Optional.of(kind);
        }
      }
      return Optional.empty();
    }
  }

  /**
   * A value a parameter may take.
   *
   * @param value the code value, or the text sent
   * @param scheme the coding scheme of a coded value, null for a text value
   * @param meaning the text of a coded value, null for a text value
   */
  public record Option(String value, String scheme, String meaning) {

    public Option {
      Objects.requireNonNull(value);
    }

    public boolean coded() {
      return scheme != null;
    }

    /**
     * What the user reads: the meaning of a code, else the value with its underscores as spaces.
     */
    public String label() {
      return StringUtil.hasText(meaning) ? meaning : value.replace('_', ' ');
    }

    JsonValue toJson() {
      if (!coded() && meaning == null) {
        return JsonUtil.createValue(value);
      }
      var json = JsonUtil.createObjectBuilder().add("value", value); // NON-NLS
      if (scheme != null) {
        json.add("scheme", scheme); // NON-NLS
      }
      if (meaning != null) {
        json.add("meaning", meaning); // NON-NLS
      }
      return json.build();
    }

    static Optional<Option> of(JsonValue json) {
      if (json instanceof JsonString text) {
        return StringUtil.hasText(text.getString())
            ? Optional.of(new Option(text.getString(), null, null))
            : Optional.empty();
      }
      if (json instanceof JsonObject object) {
        String value = object.getString("value", null); // NON-NLS
        if (!StringUtil.hasText(value)) {
          return Optional.empty();
        }
        String scheme = object.getString("scheme", null); // NON-NLS
        return Optional.of(
            new Option(
                value,
                StringUtil.hasText(scheme) ? scheme : null,
                object.getString("meaning", null))); // NON-NLS
      }
      return Optional.empty();
    }
  }

  public TaskParameter {
    Objects.requireNonNull(name);
    Objects.requireNonNull(kind);
    options = List.copyOf(options);
  }

  /** The parameter as {@code scheme:code}, unique in its task. */
  public String key() {
    return name.getCodingSchemeDesignator() + ":" + name.getCodeValue();
  }

  /** The text of the parameter for the user. */
  public String label() {
    String meaning = name.getCodeMeaning();
    return StringUtil.hasText(meaning) ? meaning : name.getCodeValue();
  }

  /**
   * Reads one parameter of a catalog entry; a parameter of an unknown type, without a name or
   * without the options its type needs is left out, so that one bad entry does not hide the task.
   *
   * @param taskScheme the coding scheme of the task, for a parameter that gives none
   */
  static Optional<TaskParameter> of(JsonObject json, String taskScheme) {
    String value = json.getString("value", null); // NON-NLS
    String type = json.getString("type", null); // NON-NLS
    Optional<Kind> kind = Kind.of(type);
    if (!StringUtil.hasText(value) || kind.isEmpty()) {
      LOGGER.warn("A task parameter without a name or of an unknown type is ignored: {}", json);
      return Optional.empty();
    }
    String scheme = json.getString("scheme", taskScheme); // NON-NLS
    List<Option> options = new ArrayList<>();
    JsonArray array = json.getJsonArray("options"); // NON-NLS
    if (array != null) {
      array.forEach(o -> Option.of(o).ifPresent(options::add));
    }
    if (kind.get() == Kind.BOOLEAN ? options.size() != 2 : options.isEmpty()) {
      LOGGER.warn("The task parameter {} has not the options of its type", value);
      return Optional.empty();
    }
    return Optional.of(
        new TaskParameter(
            new Code(value, scheme, null, json.getString("meaning", value)), // NON-NLS
            kind.get(),
            options));
  }

  JsonObject toJson() {
    JsonArrayBuilder array = JsonUtil.createArrayBuilder();
    options.forEach(o -> array.add(o.toJson()));
    return JsonUtil.createObjectBuilder()
        .add("value", name.getCodeValue()) // NON-NLS
        .add("scheme", name.getCodingSchemeDesignator()) // NON-NLS
        .add("meaning", label()) // NON-NLS
        .add("type", kind.id()) // NON-NLS
        .add("options", array) // NON-NLS
        .build();
  }

  /** The value before the user chose: false, the first option, or nothing checked. */
  public Object defaultValue() {
    return switch (kind) {
      case BOOLEAN -> Boolean.FALSE;
      case CHOICE -> options.getFirst().value();
      case LIST -> List.of();
    };
  }

  /** The value if it is one this parameter may take, else its default. */
  public Object validOrDefault(Object value) {
    return accepts(value) ? value : defaultValue();
  }

  private boolean accepts(Object value) {
    return switch (kind) {
      case BOOLEAN -> value instanceof Boolean;
      case CHOICE -> value instanceof String text && option(text).isPresent();
      case LIST ->
          value instanceof Collection<?> values
              && values.stream().allMatch(v -> v instanceof String s && option(s).isPresent());
    };
  }

  private Optional<Option> option(String value) {
    return options.stream().filter(o -> o.value().equals(value)).findFirst();
  }

  /**
   * The Content Items of a value: a {@link Boolean} for a boolean, the value of an option for a
   * choice, a collection of option values for a list.
   *
   * @throws IllegalArgumentException when the value is not one the parameter may take
   */
  List<UpsParameters.Parameter> encode(Object value) {
    if (!accepts(value)) {
      throw new IllegalArgumentException(
          "Not a value of the parameter " + name.getCodeValue() + ": " + value);
    }
    return switch (kind) {
      case BOOLEAN -> List.of(item(options.get(Boolean.TRUE.equals(value) ? 0 : 1)));
      case CHOICE -> List.of(item(option((String) value).orElseThrow()));
      case LIST -> {
        List<UpsParameters.Parameter> items = new ArrayList<>();
        // the order of the options, each value once, whatever the order it was checked in
        var checked = new LinkedHashSet<>((Collection<?>) value);
        for (Option option : options) {
          if (checked.contains(option.value())) {
            items.add(item(option));
          }
        }
        yield items;
      }
    };
  }

  private UpsParameters.Parameter item(Option option) {
    String parameter = key();
    return option.coded()
        ? new UpsParameters.Parameter(
            parameter,
            "CODE", // NON-NLS
            option.scheme() + ":" + option.value(),
            label(),
            option.meaning())
        : new UpsParameters.Parameter(parameter, "TEXT", option.value(), label(), null); // NON-NLS
  }
}

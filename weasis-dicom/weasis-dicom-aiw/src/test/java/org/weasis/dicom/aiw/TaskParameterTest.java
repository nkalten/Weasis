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

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import java.io.StringReader;
import java.util.List;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Tag;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;

/** The parameters a site declares for a task, and the Content Items a chosen value becomes. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class TaskParameterTest {

  private static final String FAST =
      """
      {"value": "FAST", "scheme": "99SITE", "meaning": "Fast mode", "type": "boolean",
       "options": [{"value": "373066001", "scheme": "SCT", "meaning": "Yes"},
                   {"value": "373067005", "scheme": "SCT", "meaning": "No"}]}
      """;
  private static final String OUTPUT =
      """
      {"value": "OUTPUT_TYPE", "meaning": "Output type", "type": "choice",
       "options": ["dicom_seg", "dicom_rtstruct"]}
      """;
  private static final String ROIS =
      """
      {"value": "ROIS", "scheme": "99SITE", "meaning": "ROI subset", "type": "list",
       "options": ["spleen", "kidney_right", "liver"]}
      """;

  private static JsonObject json(String text) {
    try (var reader = Json.createReader(new StringReader(text))) {
      return reader.readObject();
    }
  }

  private static TaskParameter parameter(String text) {
    return TaskParameter.of(json(text), "99TASK").orElseThrow();
  }

  @Test
  void a_boolean_is_one_coded_item_with_the_meanings_of_the_site() {
    TaskParameter fast = parameter(FAST);
    Attributes yes = UpsParameters.item(fast.encode(true).getFirst(), "99TASK");
    Attributes no = UpsParameters.item(fast.encode(false).getFirst(), "99TASK");
    Attributes name = yes.getNestedDataset(Tag.ConceptNameCodeSequence);
    Attributes value = yes.getNestedDataset(Tag.ConceptCodeSequence);

    assertAll(
        () -> assertEquals("CODE", yes.getString(Tag.ValueType)),
        () -> assertEquals("FAST", name.getString(Tag.CodeValue)),
        () -> assertEquals("99SITE", name.getString(Tag.CodingSchemeDesignator)),
        () -> assertEquals("Fast mode", name.getString(Tag.CodeMeaning)),
        () -> assertEquals("373066001", value.getString(Tag.CodeValue)),
        () -> assertEquals("SCT", value.getString(Tag.CodingSchemeDesignator)),
        () -> assertEquals("Yes", value.getString(Tag.CodeMeaning)),
        () ->
            assertEquals(
                "373067005",
                no.getNestedDataset(Tag.ConceptCodeSequence).getString(Tag.CodeValue)));
  }

  @Test
  void a_text_choice_is_one_text_item_named_in_the_scheme_of_the_task() {
    TaskParameter output = parameter(OUTPUT);
    Attributes item = UpsParameters.item(output.encode("dicom_rtstruct").getFirst(), "99TASK");

    assertAll(
        () -> assertEquals("TEXT", item.getString(Tag.ValueType)),
        () -> assertEquals("dicom_rtstruct", item.getString(Tag.TextValue)),
        () ->
            assertEquals(
                "99TASK",
                item.getNestedDataset(Tag.ConceptNameCodeSequence)
                    .getString(Tag.CodingSchemeDesignator)),
        () -> assertEquals("dicom_seg", output.defaultValue()));
  }

  @Test
  void a_list_is_one_text_item_per_value_in_the_order_of_the_options_and_none_when_empty() {
    TaskParameter rois = parameter(ROIS);
    List<UpsParameters.Parameter> items = rois.encode(List.of("liver", "spleen"));

    assertAll(
        () -> assertEquals(List.of("spleen", "liver"), items.stream().map(p -> p.value()).toList()),
        () -> assertTrue(items.stream().allMatch(p -> "TEXT".equals(p.type()))),
        () -> assertTrue(items.stream().allMatch(p -> "99SITE:ROIS".equals(p.name()))),
        () -> assertTrue(rois.encode(List.of()).isEmpty()),
        () -> assertEquals("kidney right", rois.options().get(1).label()));
  }

  @Test
  void a_value_the_parameter_does_not_offer_is_refused_or_replaced_by_the_default() {
    TaskParameter output = parameter(OUTPUT);
    TaskParameter rois = parameter(ROIS);

    assertAll(
        () -> assertThrows(IllegalArgumentException.class, () -> output.encode("nifti")),
        () -> assertThrows(IllegalArgumentException.class, () -> rois.encode(List.of("brain"))),
        () -> assertThrows(IllegalArgumentException.class, () -> parameter(FAST).encode("yes")),
        () -> assertEquals("dicom_seg", output.validOrDefault("nifti")),
        () -> assertEquals(List.of(), rois.validOrDefault(List.of("brain"))),
        () -> assertEquals(List.of("liver"), rois.validOrDefault(List.of("liver"))));
  }

  @Test
  void a_parameter_of_an_unknown_type_or_without_its_options_is_left_out() {
    assertAll(
        () ->
            assertTrue(
                TaskParameter.of(json("{\"value\": \"X\", \"type\": \"date\"}"), "99T").isEmpty()),
        () ->
            assertTrue(
                TaskParameter.of(
                        json("{\"value\": \"X\", \"type\": \"boolean\", \"options\": [\"a\"]}"),
                        "99T")
                    .isEmpty()),
        () ->
            assertTrue(
                TaskParameter.of(json("{\"value\": \"X\", \"type\": \"list\"}"), "99T").isEmpty()));
  }

  @Test
  void what_is_read_is_written_back_the_same() {
    for (String text : List.of(FAST, OUTPUT, ROIS)) {
      TaskParameter parameter = parameter(text);
      assertEquals(parameter, TaskParameter.of(parameter.toJson(), "99OTHER").orElseThrow());
    }
  }
}

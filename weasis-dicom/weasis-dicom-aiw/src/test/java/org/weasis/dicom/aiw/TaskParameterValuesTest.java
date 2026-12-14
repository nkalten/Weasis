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

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.dcm4che3.data.Code;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.weasis.dicom.aiw.TaskParameter.Kind;
import org.weasis.dicom.aiw.TaskParameter.Option;
import org.weasis.dicom.aiw.UpsNodes.CatalogEntry;
import org.weasis.dicom.aiw.UpsNodes.Node;

/** The values last chosen for a task come back for its next run, as long as they are offered. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class TaskParameterValuesTest {

  @TempDir Path folder;
  private Path previous;

  private static final TaskParameter FAST =
      new TaskParameter(
          new Code("FAST", "99SITE", null, "Fast mode"),
          Kind.BOOLEAN,
          List.of(new Option("373066001", "SCT", "Yes"), new Option("373067005", "SCT", "No")));
  private static final TaskParameter OUTPUT =
      new TaskParameter(
          new Code("OUTPUT_TYPE", "99SITE", null, "Output type"),
          Kind.CHOICE,
          List.of(new Option("dicom_seg", null, null), new Option("dicom_rtstruct", null, null)));
  private static final TaskParameter ROIS =
      new TaskParameter(
          new Code("ROIS", "99SITE", null, "ROI subset"),
          Kind.LIST,
          List.of(new Option("spleen", null, null), new Option("liver", null, null)));

  private static final CatalogEntry ENTRY =
      new CatalogEntry(
          new Code("SEG", "99SITE", null, "Segmentation"), List.of(FAST, OUTPUT, ROIS));
  private static final Node NODE =
      new Node("pacs", null, true, true, null, false, 30, List.of(ENTRY));

  @AfterEach
  void restore() {
    TaskParameterValues.restore(previous);
  }

  @Test
  void a_task_never_run_starts_from_the_defaults_and_then_from_the_last_values()
      throws IOException {
    previous = TaskParameterValues.install(folder.resolve(TaskParameterValues.DOCUMENT));
    Map<String, Object> defaults = TaskParameterValues.recall(NODE, ENTRY);

    TaskParameterValues.remember(
        NODE,
        ENTRY,
        Map.of(FAST.key(), true, OUTPUT.key(), "dicom_rtstruct", ROIS.key(), List.of("liver")));
    Map<String, Object> last = TaskParameterValues.recall(NODE, ENTRY);

    assertAll(
        () -> assertEquals(TaskParameterValues.defaults(ENTRY), defaults),
        () -> assertEquals(Boolean.FALSE, defaults.get(FAST.key())),
        () -> assertEquals(true, last.get(FAST.key())),
        () -> assertEquals("dicom_rtstruct", last.get(OUTPUT.key())),
        () -> assertEquals(List.of("liver"), last.get(ROIS.key())));
  }

  @Test
  void a_value_the_catalog_no_longer_offers_falls_back_to_the_default() throws IOException {
    previous = TaskParameterValues.install(folder.resolve(TaskParameterValues.DOCUMENT));
    TaskParameterValues.remember(
        NODE, ENTRY, Map.of(OUTPUT.key(), "dicom_rtstruct", ROIS.key(), List.of("liver")));
    TaskParameter fewer =
        new TaskParameter(OUTPUT.name(), Kind.CHOICE, List.of(new Option("dicom_seg", null, null)));
    CatalogEntry changed = new CatalogEntry(ENTRY.code(), List.of(fewer, ROIS));

    Map<String, Object> values = TaskParameterValues.recall(NODE, changed);
    assertAll(
        () -> assertEquals("dicom_seg", values.get(OUTPUT.key())),
        () -> assertEquals(List.of("liver"), values.get(ROIS.key())));
  }
}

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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.dcm4che3.data.Attributes;
import org.dcm4che3.data.Code;
import org.dcm4che3.data.Tag;
import org.dcm4che3.data.VR;
import org.junit.jupiter.api.DisplayNameGeneration;
import org.junit.jupiter.api.DisplayNameGenerator.ReplaceUnderscores;
import org.junit.jupiter.api.Test;
import org.weasis.dicom.aiw.TaskBoard.Change;
import org.weasis.dicom.aiw.TaskBoard.Snapshot;
import org.weasis.dicom.aiw.TaskBoard.Task;
import org.weasis.dicom.web.ProcedureStepState;

/** What a read of the tasks of a study tells: the progress of a task, and what changed. */
@DisplayNameGeneration(ReplaceUnderscores.class)
class TaskBoardTest {

  private static final Code SEG = new Code("SEG", "99SITE", null, "Segmentation");

  private static Task task(String uid, ProcedureStepState state) {
    return new Task(uid, SEG, state, Set.of(), Set.of());
  }

  private static Snapshot loaded(Task... tasks) {
    return new Snapshot(List.of(tasks), true, null);
  }

  @Test
  void the_first_read_of_a_study_tells_nothing() {
    assertTrue(
        TaskBoard.changes(Snapshot.UNKNOWN, loaded(task("1", ProcedureStepState.COMPLETED)))
            .isEmpty());
  }

  @Test
  void a_task_in_another_state_or_new_and_already_taken_is_a_change() {
    Snapshot before =
        loaded(task("1", ProcedureStepState.SCHEDULED), task("2", ProcedureStepState.IN_PROGRESS));
    Snapshot after =
        loaded(
            task("1", ProcedureStepState.IN_PROGRESS),
            task("2", ProcedureStepState.IN_PROGRESS),
            task("3", ProcedureStepState.SCHEDULED),
            task("4", ProcedureStepState.COMPLETED));

    List<Change> changes = TaskBoard.changes(before, after);
    assertAll(
        () ->
            assertEquals(
                List.of("1", "4"), changes.stream().map(c -> c.task().workitem()).toList()),
        () -> assertEquals(ProcedureStepState.SCHEDULED, changes.get(0).before()),
        () -> assertNull(changes.get(1).before()));
  }

  @Test
  void a_task_reads_the_progress_and_the_reason_the_performer_gave() {
    Attributes workitem = new Attributes();
    workitem.setString(Tag.SOPInstanceUID, VR.UI, "1.2.3");
    workitem.setString(Tag.ProcedureStepState, VR.CS, "CANCELED");
    workitem.setString(Tag.ScheduledProcedureStepStartDateTime, VR.DT, "20261204101500");
    Attributes progress = new Attributes();
    progress.setDouble(Tag.ProcedureStepProgress, VR.DS, 42.4);
    progress.setString(Tag.ProcedureStepProgressDescription, VR.ST, "Inference");
    progress.setString(Tag.ReasonForCancellation, VR.LT, "Out of memory");
    workitem.newSequence(Tag.ProcedureStepProgressInformationSequence, 1).add(progress);

    Task task = Task.of(workitem);
    assertAll(
        () -> assertEquals(ProcedureStepState.CANCELED, task.state()),
        () -> assertEquals(42.4, task.progress(), 1e-6),
        () -> assertEquals("Inference", task.progressText()),
        () -> assertEquals("Out of memory", task.reason()),
        () -> assertEquals("20261204101500", task.scheduled()));
  }
}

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

import java.awt.Window;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.RootPaneContainer;
import org.dcm4che3.data.Code;
import org.dcm4che3.data.Tag;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.weasis.core.api.gui.util.GuiUtils;
import org.weasis.core.api.media.data.MediaSeriesGroup;
import org.weasis.core.api.util.ResourceUtil.OtherIcon;
import org.weasis.core.api.util.ResourceUtil.ResourceIconPath;
import org.weasis.core.ui.util.ViewNotification;
import org.weasis.core.util.StringUtil;
import org.weasis.dicom.aiw.AiTasks.Desk;
import org.weasis.dicom.aiw.TaskBoard.Change;
import org.weasis.dicom.aiw.TaskBoard.Snapshot;
import org.weasis.dicom.aiw.TaskBoard.Task;
import org.weasis.dicom.aiw.UpsNodes.CatalogEntry;
import org.weasis.dicom.aiw.ui.TaskLaunchDialog;
import org.weasis.dicom.codec.DicomSeries;
import org.weasis.dicom.codec.TagD;
import org.weasis.dicom.explorer.DicomModel;
import org.weasis.dicom.explorer.hp.HpStudies;
import org.weasis.dicom.explorer.items.ExplorerAction;
import org.weasis.dicom.explorer.items.ExplorerActionProvider;
import org.weasis.dicom.explorer.items.ExplorerTarget;
import org.weasis.dicom.explorer.items.SeriesBadge;
import org.weasis.dicom.explorer.items.StudyBadge;
import org.weasis.dicom.web.ProcedureStepState;

/**
 * The <i>AI tasks</i> group of the DICOM explorer: for a study that came from a DICOMweb server
 * enabled in {@link UpsNodes}, the tasks of the catalog of that server on the selected series or on
 * the whole study. An entry runs a task (after asking the values of its parameters, when it has
 * some), cancels a queued one, states a running one, or opens the results of a finished one.
 *
 * <p>The state of the tasks shows without opening the menu: a mark on each series (queued, running
 * with its progress, results to open, last run canceled), a line on the study next to the button of
 * the group, and a short notice when a task is sent, starts, finishes or is canceled.
 *
 * <p>Nothing here waits for the server: the entries are built from the {@link TaskBoard}, and an
 * entry that calls the server does it in the background, then has the board read the study again.
 */
@Extension
public class AiTasksProvider implements ExplorerActionProvider {

  private static final Logger LOGGER = LoggerFactory.getLogger(AiTasksProvider.class);

  public static final String ID = "ai-tasks"; // NON-NLS

  private static final ExecutorService WORKER = Executors.newVirtualThreadPerTaskExecutor();

  static {
    // one listener for the application: the board tells the explorer which study has news
    TaskBoard.get()
        .setListener(
            (studyUid, changes) -> {
              HpStudies.model().ifPresent(model -> AiTasks.announce(model, studyUid));
              notice(changes);
            });
  }

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public String getTitle() {
    return Messages.getString("AiTasks.title");
  }

  @Override
  public ResourceIconPath getIcon() {
    return OtherIcon.AI_TASK;
  }

  @Override
  public List<ExplorerAction> getActions(ExplorerTarget target) {
    Optional<Desk> found = AiTasks.desk(target);
    if (found.isEmpty()) {
      return List.of();
    }
    Desk desk = found.get();
    Snapshot snapshot = TaskBoard.get().snapshot(desk.studyUid(), desk.source());
    return actions(desk, snapshot);
  }

  /** The entries of a desk for what is known of its tasks. */
  static List<ExplorerAction> actions(Desk desk, Snapshot snapshot) {
    List<ExplorerAction> actions = new ArrayList<>();
    if (!snapshot.loaded()) {
      actions.add(
          ExplorerAction.info(
              "state", // NON-NLS
              snapshot.error() == null
                  ? Messages.getString("AiTasks.loading")
                  : Messages.format("AiTasks.failed", snapshot.error())));
    } else {
      boolean write = desk.node().writeAllowed();
      for (CatalogEntry entry : desk.node().catalog()) {
        Code code = entry.code();
        String name = entry.label();
        String key = code.getCodeValue();
        List<Task> tasks =
            snapshot.tasks().stream().filter(t -> t.is(code) && desk.covers(t)).toList();
        boolean pending = false;
        for (Task task : tasks) {
          switch (task.state()) {
            case SCHEDULED -> {
              pending = true;
              actions.add(
                  write
                      ? ExplorerAction.of(
                          "cancel." + key, // NON-NLS
                          Messages.format("AiTasks.cancel", name),
                          () ->
                              background(
                                  () -> AiTasks.cancel(desk, task.workitem()),
                                  Messages.format("AiTasks.notice.cancel_sent", name),
                                  name,
                                  desk))
                      : ExplorerAction.info(
                          "queued." + key, Messages.format("AiTasks.queued", name))); // NON-NLS
            }
            case IN_PROGRESS -> {
              pending = true;
              actions.add(
                  ExplorerAction.info(
                      "running." + key, // NON-NLS
                      task.progress() == null
                          ? Messages.format("AiTasks.running", name)
                          : Messages.format(
                              "AiTasks.running_progress", name, percent(task.progress()))));
            }
            case COMPLETED -> {
              if (task.ready()) {
                actions.add(
                    ExplorerAction.of(
                        "open." + key, // NON-NLS
                        Messages.format("AiTasks.open", name),
                        () -> AiTasks.open(desk, task)));
              }
            }
            case null, default -> {
              // canceled, or a state that is not of the standard: said below for the last run
            }
          }
        }
        Optional<Task> last = latest(tasks);
        if (!pending && last.isPresent() && last.get().state() == ProcedureStepState.CANCELED) {
          actions.add(
              ExplorerAction.info(
                  "canceled." + key, // NON-NLS
                  Messages.format("AiTasks.canceled", name, reason(last.get()))));
        }
        if (!pending && write) {
          actions.add(runAction(desk, entry));
        }
      }
      if (snapshot.error() != null) {
        actions.add(
            ExplorerAction.info(
                "state", Messages.format("AiTasks.failed", snapshot.error()))); // NON-NLS
      }
    }
    actions.add(
        ExplorerAction.of(
            "refresh", Messages.getString("AiTasks.refresh"), () -> AiTasks.refresh(desk)));
    return actions;
  }

  /**
   * The entry that runs a task: at once for a task without parameters, after the dialog of its
   * parameters otherwise.
   */
  private static ExplorerAction runAction(Desk desk, CatalogEntry entry) {
    String name = entry.label();
    String id = "run." + entry.code().getCodeValue(); // NON-NLS
    String sent = Messages.format("AiTasks.notice.sent", name);
    if (entry.parameters().isEmpty()) {
      return ExplorerAction.of(
          id,
          Messages.format("AiTasks.run", name),
          () -> background(() -> AiTasks.run(desk, entry.code()), sent, name, desk));
    }
    return ExplorerAction.of(
        id,
        Messages.format("AiTasks.run_with", name),
        () ->
            TaskLaunchDialog.ask(desk, entry)
                .ifPresent(
                    values ->
                        background(
                            () -> {
                              remember(desk, entry, values);
                              AiTasks.run(desk, entry, values);
                            },
                            sent,
                            name,
                            desk)));
  }

  private static void remember(Desk desk, CatalogEntry entry, Map<String, Object> values) {
    try {
      TaskParameterValues.remember(desk.node(), entry, values);
    } catch (IOException | RuntimeException e) {
      LOGGER.warn("Cannot keep the values of the parameters of {}", entry.code(), e);
    }
  }

  /** A call to the server. */
  @FunctionalInterface
  interface Call {
    void run() throws Exception;
  }

  /**
   * Runs a call off the event dispatch thread, tells the user whether the server took it, then
   * reads the tasks of the study again.
   */
  private static void background(Call call, String done, String name, Desk desk) {
    WORKER.execute(
        () -> {
          try {
            call.run();
            notice(done);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          } catch (Exception e) {
            LOGGER.warn("AI task request failed on study {}", desk.studyUid(), e);
            notice(
                Messages.format(
                    "AiTasks.notice.failed",
                    name,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
          }
          AiTasks.refresh(desk);
        });
  }

  /** What changed in the tasks of a study, in one notice. */
  private static void notice(List<Change> changes) {
    List<String> lines = new ArrayList<>();
    for (Change change : changes) {
      noticeOf(change.task()).ifPresent(lines::add);
    }
    if (!lines.isEmpty()) {
      notice(String.join("  \u2022  ", lines));
    }
  }

  /** The notice of a task that reached its state, empty for a state not worth telling. */
  static Optional<String> noticeOf(Task task) {
    String name = task.label();
    return switch (task.state()) {
      case IN_PROGRESS -> Optional.of(Messages.format("AiTasks.notice.started", name));
      case COMPLETED ->
          Optional.of(
              Messages.format(
                  task.ready() ? "AiTasks.notice.completed" : "AiTasks.notice.completed_empty",
                  name));
      case CANCELED -> Optional.of(Messages.format("AiTasks.canceled", name, reason(task)));
      case null, default -> Optional.empty();
    };
  }

  /** A short message over the main window, which does not take the focus. */
  private static void notice(String message) {
    try {
      Window window = GuiUtils.getUICore().getApplicationWindow();
      if (window instanceof RootPaneContainer container) {
        ViewNotification.show(container.getRootPane(), message);
      }
    } catch (RuntimeException | LinkageError e) {
      LOGGER.debug("No window to show the notice {}", message, e);
    }
  }

  private static String reason(Task task) {
    return StringUtil.hasText(task.reason())
        ? task.reason()
        : Messages.getString("AiTasks.no_reason");
  }

  private static int percent(double progress) {
    return (int) Math.round(progress);
  }

  /**
   * The most recent of tasks of one code: the latest Scheduled Procedure Step Start DateTime, the
   * last listed when the server gives none.
   */
  static Optional<Task> latest(List<Task> tasks) {
    Task last = null;
    for (Task task : tasks) {
      if (last == null
          || task.scheduled() == null
          || last.scheduled() == null
          || task.scheduled().compareTo(last.scheduled()) >= 0) {
        last = task;
      }
    }
    return Optional.ofNullable(last);
  }

  /** The tasks of each code, in the order the server listed them. */
  private static Collection<List<Task>> byCode(List<Task> tasks) {
    Map<String, List<Task>> byCode = new LinkedHashMap<>();
    for (Task task : tasks) {
      if (task.code() != null) {
        byCode
            .computeIfAbsent(
                task.code().getCodingSchemeDesignator() + ":" + task.code().getCodeValue(),
                _ -> new ArrayList<>())
            .add(task);
      }
    }
    return byCode.values();
  }

  /** The tasks that stand for a code on a series: every pending one, and the latest of them. */
  private static List<Task> standing(Snapshot snapshot, String seriesUid) {
    List<Task> standing = new ArrayList<>();
    for (List<Task> tasks :
        byCode(snapshot.tasks().stream().filter(t -> t.on(seriesUid)).toList())) {
      tasks.stream().filter(Task::pending).forEach(standing::add);
      latest(tasks).filter(t -> !t.pending()).ifPresent(standing::add);
    }
    return standing;
  }

  /** The state of a task in a few words, for a tooltip. */
  static String stateText(Task task) {
    return switch (task.state()) {
      case SCHEDULED -> Messages.getString("AiTasks.state.queued");
      case IN_PROGRESS -> {
        if (task.progress() == null) {
          yield StringUtil.hasText(task.progressText())
              ? Messages.format("AiTasks.state.running_step", task.progressText())
              : Messages.getString("AiTasks.state.running");
        }
        yield StringUtil.hasText(task.progressText())
            ? Messages.format(
                "AiTasks.state.progress_step", percent(task.progress()), task.progressText())
            : Messages.format("AiTasks.state.progress", percent(task.progress()));
      }
      case COMPLETED ->
          task.ready()
              ? Messages.getString("AiTasks.state.ready")
              : Messages.getString("AiTasks.state.completed");
      case CANCELED -> Messages.format("AiTasks.state.canceled", reason(task));
      case null, default -> Messages.getString("AiTasks.state.unknown");
    };
  }

  private static String tooltip(List<Task> tasks) {
    StringBuilder lines = new StringBuilder();
    for (Task task : tasks) {
      if (!lines.isEmpty()) {
        lines.append('\n');
      }
      lines.append(Messages.format("AiTasks.tip", task.label(), stateText(task)));
    }
    return lines.toString();
  }

  @Override
  public Optional<SeriesBadge> getBadge(DicomSeries series) {
    DicomModel model = HpStudies.model().orElse(null);
    if (model == null) {
      return Optional.empty();
    }
    MediaSeriesGroup study = model.getParent(series, DicomModel.study);
    String studyUid =
        study == null ? null : TagD.getTagValue(study, Tag.StudyInstanceUID, String.class);
    String seriesUid = TagD.getTagValue(series, Tag.SeriesInstanceUID, String.class);
    if (studyUid == null || seriesUid == null) {
      return Optional.empty();
    }
    // only what is already known: a mark never starts a request
    return badge(TaskBoard.get().peek(studyUid), seriesUid, model);
  }

  /**
   * The mark of a series, by what matters most: a task running (with its progress), a task queued,
   * results to open, the last run of a task canceled. Results whose series are all in the model are
   * opened already and leave no mark.
   */
  static Optional<SeriesBadge> badge(Snapshot snapshot, String seriesUid, DicomModel model) {
    List<Task> standing = standing(snapshot, seriesUid);
    List<Task> shown =
        standing.stream()
            .filter(
                t -> t.pending() || t.state() == ProcedureStepState.CANCELED || unopened(t, model))
            .toList();
    if (shown.isEmpty()) {
      return Optional.empty();
    }
    String tooltip = tooltip(shown);
    Optional<Task> running =
        shown.stream().filter(t -> t.state() == ProcedureStepState.IN_PROGRESS).findFirst();
    if (running.isPresent()) {
      Double progress = running.get().progress();
      String label =
          progress == null
              ? Messages.getString("AiTasks.badge.running")
              : Messages.format("AiTasks.badge.progress", percent(progress));
      return Optional.of(new SeriesBadge(OtherIcon.AI_TASK, label, tooltip));
    }
    if (shown.stream().anyMatch(t -> t.state() == ProcedureStepState.SCHEDULED)) {
      return Optional.of(
          new SeriesBadge(OtherIcon.AI_TASK, Messages.getString("AiTasks.badge.queued"), tooltip));
    }
    if (shown.stream().anyMatch(t -> unopened(t, model))) {
      return Optional.of(
          new SeriesBadge(OtherIcon.AI_RESULT, Messages.getString("AiTasks.badge.ready"), tooltip));
    }
    return Optional.of(
        new SeriesBadge(OtherIcon.AI_TASK, Messages.getString("AiTasks.badge.canceled"), tooltip));
  }

  private static boolean unopened(Task task, DicomModel model) {
    return task.ready()
        && task.outputSeries().stream().anyMatch(uid -> model.getSeriesNode(uid) == null);
  }

  @Override
  public Optional<StudyBadge> getStudyBadge(MediaSeriesGroup study) {
    String studyUid = TagD.getTagValue(study, Tag.StudyInstanceUID, String.class);
    DicomModel model = HpStudies.model().orElse(null);
    if (studyUid == null || model == null) {
      return Optional.empty();
    }
    return studyBadge(TaskBoard.get().peek(studyUid), model);
  }

  /**
   * What the study says at a glance: how many tasks run, wait, have results to open, and whose last
   * run was canceled; the tooltip names each one with its state.
   */
  static Optional<StudyBadge> studyBadge(Snapshot snapshot, DicomModel model) {
    if (!snapshot.loaded()) {
      return Optional.empty();
    }
    List<Task> shown = new ArrayList<>();
    int running = 0;
    int queued = 0;
    int ready = 0;
    int canceled = 0;
    for (List<Task> tasks : byCode(snapshot.tasks())) {
      for (Task task : tasks) {
        if (task.state() == ProcedureStepState.IN_PROGRESS) {
          running++;
          shown.add(task);
        } else if (task.state() == ProcedureStepState.SCHEDULED) {
          queued++;
          shown.add(task);
        } else if (unopened(task, model)) {
          ready++;
          shown.add(task);
        }
      }
      Optional<Task> last = latest(tasks);
      if (tasks.stream().noneMatch(Task::pending)
          && last.isPresent()
          && last.get().state() == ProcedureStepState.CANCELED) {
        canceled++;
        shown.add(last.get());
      }
    }
    List<String> parts = new ArrayList<>();
    count(parts, running, "AiTasks.study.running");
    count(parts, queued, "AiTasks.study.queued");
    count(parts, ready, "AiTasks.study.ready");
    count(parts, canceled, "AiTasks.study.canceled");
    if (parts.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new StudyBadge(String.join(", ", parts), tooltip(shown)));
  }

  private static void count(List<String> parts, int count, String key) {
    if (count > 0) {
      parts.add(Messages.format(key, count));
    }
  }
}

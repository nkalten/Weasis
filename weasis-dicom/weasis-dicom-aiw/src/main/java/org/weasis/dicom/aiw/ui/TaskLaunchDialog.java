/*
 * Copyright (c) 2026 Weasis Team and other contributors.
 *
 * This program and the accompanying materials are made available under the terms of the Eclipse
 * Public License 2.0 which is available at https://www.eclipse.org/legal/epl-2.0, or the Apache
 * License, Version 2.0 which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package org.weasis.dicom.aiw.ui;

import com.formdev.flatlaf.FlatClientProperties;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.AbstractAction;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.miginfocom.swing.MigLayout;
import org.weasis.core.api.gui.util.GuiUtils;
import org.weasis.core.util.StringUtil;
import org.weasis.dicom.aiw.AiTasks.Desk;
import org.weasis.dicom.aiw.Messages;
import org.weasis.dicom.aiw.TaskParameter;
import org.weasis.dicom.aiw.TaskParameter.Option;
import org.weasis.dicom.aiw.TaskParameterValues;
import org.weasis.dicom.aiw.UpsNodes.CatalogEntry;

/**
 * Asks the values of the parameters of a task before it is run: a check box for a yes or no, radio
 * buttons or a list for a choice, a list to check with a filter for a set of values. It starts from
 * the values last chosen for that task on that server, and only returns them: the caller runs the
 * task.
 */
public final class TaskLaunchDialog extends JDialog {

  /**
   * Up to this many options, a choice shows them all as radio buttons; beyond, a drop-down list.
   */
  private static final int MAX_RADIO = 3;

  /** The width the dialog takes at least, before scaling. */
  private static final int MIN_WIDTH = 480;

  /** The editor of the value of one parameter. */
  private interface Field {
    Object value();

    void set(Object value);
  }

  private final CatalogEntry entry;
  private final Map<String, Field> fields = new LinkedHashMap<>();
  private Map<String, Object> result;

  private TaskLaunchDialog(Window owner, Desk desk, CatalogEntry entry) {
    super(
        owner,
        Messages.format("TaskLaunchDialog.title", entry.label()),
        ModalityType.APPLICATION_MODAL);
    this.entry = entry;
    setContentPane(content(desk));
    TaskParameterValues.recall(desk.node(), entry).forEach(this::set);
    getRootPane()
        .registerKeyboardAction(
            _ -> dispose(),
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
    pack();
    setSize(Math.max(getWidth(), GuiUtils.getScaleLength(MIN_WIDTH)), getHeight());
  }

  /**
   * Shows the dialog of a task; empty when the user closed it without running the task.
   *
   * @return the value of each parameter, by {@link TaskParameter#key()}
   */
  public static Optional<Map<String, Object>> ask(Desk desk, CatalogEntry entry) {
    Window owner = GuiUtils.getUICore().getApplicationWindow();
    TaskLaunchDialog dialog = new TaskLaunchDialog(owner, desk, entry);
    GuiUtils.showCenterScreen(dialog, owner);
    return Optional.ofNullable(dialog.result);
  }

  private JPanel content(Desk desk) {
    JPanel panel =
        new JPanel(new MigLayout("ins dialog, wrap 2, fill", "[][grow,fill]")); // NON-NLS
    JLabel title = new JLabel(entry.label());
    title.putClientProperty(FlatClientProperties.STYLE_CLASS, "h3"); // NON-NLS
    panel.add(title, "span"); // NON-NLS
    JLabel scope =
        new JLabel(
            desk.target().wholeStudy()
                ? Messages.getString("TaskLaunchDialog.on_study")
                : Messages.format(
                    "TaskLaunchDialog.on_series",
                    desk.target().series().size(),
                    desk.target().studySeriesCount()));
    scope.setForeground(UIManager.getColor("Label.disabledForeground")); // NON-NLS
    panel.add(scope, "span, gapbottom unrel"); // NON-NLS

    for (TaskParameter parameter : entry.parameters()) {
      switch (parameter.kind()) {
        case BOOLEAN -> {
          BooleanField field = new BooleanField(parameter);
          panel.add(field.box, "span, growx 0"); // NON-NLS
          fields.put(parameter.key(), field);
        }
        case CHOICE -> {
          panel.add(new JLabel(parameter.label() + StringUtil.COLON));
          JComponent component;
          Field field;
          if (parameter.options().size() <= MAX_RADIO) {
            RadioField radio = new RadioField(parameter);
            component = radio.panel;
            field = radio;
          } else {
            ComboField combo = new ComboField(parameter);
            component = combo.combo;
            field = combo;
          }
          panel.add(component, "wmin 0"); // NON-NLS
          fields.put(parameter.key(), field);
        }
        case LIST -> {
          ListField field = new ListField(parameter);
          panel.add(
              new JLabel(parameter.label() + StringUtil.COLON), "span, gaptop rel"); // NON-NLS
          panel.add(field.panel, "span, grow, push, wmin 0"); // NON-NLS
          fields.put(parameter.key(), field);
        }
      }
    }

    JButton reset = new JButton(Messages.common("reset"));
    reset.setToolTipText(Messages.getString("TaskLaunchDialog.reset_tip"));
    reset.addActionListener(_ -> TaskParameterValues.defaults(entry).forEach(this::set));
    JButton cancel = new JButton(Messages.common("cancel"));
    cancel.addActionListener(_ -> dispose());
    JButton run = new JButton(Messages.getString("TaskLaunchDialog.run"));
    run.addActionListener(_ -> run());
    getRootPane().setDefaultButton(run);
    panel.add(reset, "span, split 3, gaptop para"); // NON-NLS
    panel.add(cancel, "gapbefore push, tag cancel"); // NON-NLS
    panel.add(run, "tag ok"); // NON-NLS
    return panel;
  }

  private void set(String key, Object value) {
    Field field = fields.get(key);
    if (field != null) {
      field.set(value);
    }
  }

  private void run() {
    Map<String, Object> values = new LinkedHashMap<>();
    fields.forEach((key, field) -> values.put(key, field.value()));
    result = values;
    dispose();
  }

  /** A yes or no: checked is the first option of the parameter. */
  private static final class BooleanField implements Field {
    final JCheckBox box;

    BooleanField(TaskParameter parameter) {
      box = new JCheckBox(parameter.label());
    }

    @Override
    public Object value() {
      return box.isSelected();
    }

    @Override
    public void set(Object value) {
      box.setSelected(Boolean.TRUE.equals(value));
    }
  }

  /** A choice among a few options, all in sight. */
  private static final class RadioField implements Field {
    final JPanel panel = new JPanel(new MigLayout("ins 0, gapx unrel")); // NON-NLS
    final Map<String, JRadioButton> buttons = new LinkedHashMap<>();

    RadioField(TaskParameter parameter) {
      ButtonGroup group = new ButtonGroup();
      for (Option option : parameter.options()) {
        JRadioButton button = new JRadioButton(option.label());
        group.add(button);
        panel.add(button);
        buttons.put(option.value(), button);
      }
    }

    @Override
    public Object value() {
      return buttons.entrySet().stream()
          .filter(e -> e.getValue().isSelected())
          .map(Map.Entry::getKey)
          .findFirst()
          .orElse(buttons.keySet().iterator().next());
    }

    @Override
    public void set(Object value) {
      JRadioButton button = buttons.get(value);
      if (button != null) {
        button.setSelected(true);
      }
    }
  }

  /** A choice among many options, in a drop-down list. */
  private static final class ComboField implements Field {
    final JComboBox<Option> combo;

    ComboField(TaskParameter parameter) {
      combo = new JComboBox<>(parameter.options().toArray(Option[]::new));
      combo.setRenderer(
          (list, option, index, selected, focus) -> {
            JLabel label = new JLabel(option == null ? "" : option.label());
            label.setOpaque(selected);
            label.setBackground(list.getSelectionBackground());
            label.setForeground(selected ? list.getSelectionForeground() : list.getForeground());
            label.setBorder(GuiUtils.getEmptyBorder(4, 2));
            return label;
          });
      GuiUtils.shrinkable(combo);
    }

    @Override
    public Object value() {
      Option option = (Option) combo.getSelectedItem();
      return option == null ? null : option.value();
    }

    @Override
    public void set(Object value) {
      for (int i = 0; i < combo.getItemCount(); i++) {
        if (combo.getItemAt(i).value().equals(value)) {
          combo.setSelectedIndex(i);
          return;
        }
      }
    }
  }

  /**
   * Values to check among many, such as the structures to segment: a filter, the list with a check
   * box per value, buttons to check all, or what the filter shows, and to uncheck all, and how many
   * are checked.
   */
  private static final class ListField implements Field {
    final JPanel panel = new JPanel(new MigLayout("ins 0, wrap 1, fill", "[grow,fill]")); // NON-NLS
    final TaskParameter parameter;
    final Set<String> checked = new LinkedHashSet<>();
    final DefaultListModel<Option> shown = new DefaultListModel<>();
    final JList<Option> list = new JList<>(shown);
    final JTextField filter = new JTextField();
    final JLabel count = new JLabel();
    final JButton all = new JButton();

    ListField(TaskParameter parameter) {
      this.parameter = parameter;
      filter.putClientProperty(
          FlatClientProperties.PLACEHOLDER_TEXT, Messages.getString("TaskLaunchDialog.filter"));
      filter.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
      filter.getDocument().addDocumentListener(new FilterListener());
      panel.add(filter);

      JCheckBox cell = new JCheckBox();
      list.setCellRenderer(
          (l, option, index, selected, focus) -> {
            cell.setText(option.label());
            cell.setSelected(checked.contains(option.value()));
            cell.setOpaque(true);
            cell.setBackground(selected ? l.getSelectionBackground() : l.getBackground());
            cell.setForeground(selected ? l.getSelectionForeground() : l.getForeground());
            return cell;
          });
      list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
      list.setVisibleRowCount(10);
      list.addMouseListener(
          new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
              int index = list.locationToIndex(e.getPoint());
              if (index >= 0 && list.getCellBounds(index, index).contains(e.getPoint())) {
                toggle(List.of(shown.get(index)));
              }
            }
          });
      list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "toggle"); // NON-NLS
      list.getActionMap()
          .put(
              "toggle", // NON-NLS
              new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                  toggle(list.getSelectedValuesList());
                }
              });
      panel.add(new JScrollPane(list), "grow, push, hmin 120lp"); // NON-NLS

      all.addActionListener(
          _ -> {
            for (int i = 0; i < shown.size(); i++) {
              checked.add(shown.get(i).value());
            }
            changed();
          });
      JButton none = new JButton(Messages.getString("TaskLaunchDialog.uncheck_all"));
      none.addActionListener(
          _ -> {
            checked.clear();
            changed();
          });
      count.setFont(UIManager.getFont("small.font")); // NON-NLS
      // the widest text each one can show sizes it, so that a change of text never cuts the row
      int allWidth =
          widest(
              all,
              all::setText,
              Messages.getString("TaskLaunchDialog.check_all"),
              Messages.getString("TaskLaunchDialog.check_shown"));
      int total = parameter.options().size();
      int countWidth =
          widest(
              count,
              count::setText,
              Messages.getString("TaskLaunchDialog.none_checked"),
              Messages.format("TaskLaunchDialog.checked", total, total));
      panel.add(all, "split 3, growx 0, wmin " + allWidth + "px"); // NON-NLS
      panel.add(none, "growx 0"); // NON-NLS
      panel.add(count, "gapbefore push, growx 0, wmin " + countWidth + "px"); // NON-NLS
      refill();
      changed();
    }

    /** Checks the options when one of them is unchecked, unchecks them all otherwise. */
    private void toggle(List<Option> options) {
      if (options.isEmpty()) {
        return;
      }
      boolean check = options.stream().anyMatch(o -> !checked.contains(o.value()));
      for (Option option : options) {
        if (check) {
          checked.add(option.value());
        } else {
          checked.remove(option.value());
        }
      }
      changed();
    }

    private void changed() {
      count.setText(
          checked.isEmpty()
              ? Messages.getString("TaskLaunchDialog.none_checked")
              : Messages.format(
                  "TaskLaunchDialog.checked", checked.size(), parameter.options().size()));
      list.repaint();
    }

    private void refill() {
      String text = filter.getText().trim().toLowerCase(Locale.ROOT).replace('_', ' ');
      all.setText(
          Messages.getString(
              text.isEmpty() ? "TaskLaunchDialog.check_all" : "TaskLaunchDialog.check_shown"));
      shown.clear();
      for (Option option : parameter.options()) {
        if (text.isEmpty()
            || option.label().toLowerCase(Locale.ROOT).contains(text)
            || option.value().toLowerCase(Locale.ROOT).replace('_', ' ').contains(text)) {
          shown.addElement(option);
        }
      }
    }

    /** The preferred width of a component for the widest of the texts it can show. */
    private static int widest(JComponent component, Consumer<String> setText, String... texts) {
      int width = 0;
      for (String text : texts) {
        setText.accept(text);
        width = Math.max(width, component.getPreferredSize().width);
      }
      return width;
    }

    @Override
    public Object value() {
      // in the order of the options, whatever the order they were checked in
      List<String> values = new ArrayList<>();
      for (Option option : parameter.options()) {
        if (checked.contains(option.value())) {
          values.add(option.value());
        }
      }
      return List.copyOf(values);
    }

    @Override
    public void set(Object value) {
      checked.clear();
      if (value instanceof List<?> values) {
        values.forEach(v -> checked.add(String.valueOf(v)));
      }
      changed();
    }

    private final class FilterListener implements DocumentListener {
      @Override
      public void insertUpdate(DocumentEvent e) {
        refill();
      }

      @Override
      public void removeUpdate(DocumentEvent e) {
        refill();
      }

      @Override
      public void changedUpdate(DocumentEvent e) {
        refill();
      }
    }
  }
}

/*
 * Copyright (c) 2026 Weasis Team and other contributors.
 *
 * This program and the accompanying materials are made available under the terms of the Eclipse
 * Public License 2.0 which is available at https://www.eclipse.org/legal/epl-2.0, or the Apache
 * License, Version 2.0 which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */
package org.weasis.dicom.explorer.items;

import java.util.Objects;

/**
 * What a plugin says of a study at a glance, such as tasks running: a short text next to the button
 * of its group in the header of the study, and a longer one in its tooltip.
 *
 * @param label the short text, such as "1 running, 1 ready"
 * @param tooltip the detail, one line per item; null for nothing more
 */
public record StudyBadge(String label, String tooltip) {

  public StudyBadge {
    Objects.requireNonNull(label);
  }
}

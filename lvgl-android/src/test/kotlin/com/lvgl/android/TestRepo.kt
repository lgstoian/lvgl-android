// Copyright (c) 2026 LVGL Android Framework Contributors
// SPDX-License-Identifier: MIT
//
// This file is part of the LVGL Android Framework.
// See LICENSE in the project root for full license information.
package com.lvgl.android

import java.io.File

/**
 * Locates the repository root once for every guard test.
 *
 * The old copies resolved a hardcoded relative path, which could silently point
 * outside the repository and make a guard check nothing. This fails loudly.
 */
object TestRepo {

    val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "app/src/main/java").isDirectory }
            ?: error("Cannot locate the repository root from ${File("").absoluteFile}")
    }
}

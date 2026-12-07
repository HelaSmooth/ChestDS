/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.ui.theme

import androidx.compose.material3.Typography
import io.github.chestds.launcher.Ds

/** ChestDS's fonts: Space Grotesk for titles, Inter for everything else. */
val AppTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = Ds.Display),
        displayMedium = displayMedium.copy(fontFamily = Ds.Display),
        displaySmall = displaySmall.copy(fontFamily = Ds.Display),
        headlineLarge = headlineLarge.copy(fontFamily = Ds.Display),
        headlineMedium = headlineMedium.copy(fontFamily = Ds.Display),
        headlineSmall = headlineSmall.copy(fontFamily = Ds.Display),
        titleLarge = titleLarge.copy(fontFamily = Ds.Display),
        titleMedium = titleMedium.copy(fontFamily = Ds.Body),
        titleSmall = titleSmall.copy(fontFamily = Ds.Body),
        bodyLarge = bodyLarge.copy(fontFamily = Ds.Body),
        bodyMedium = bodyMedium.copy(fontFamily = Ds.Body),
        bodySmall = bodySmall.copy(fontFamily = Ds.Body),
        labelLarge = labelLarge.copy(fontFamily = Ds.Body),
        labelMedium = labelMedium.copy(fontFamily = Ds.Body),
        labelSmall = labelSmall.copy(fontFamily = Ds.Body),
    )
}

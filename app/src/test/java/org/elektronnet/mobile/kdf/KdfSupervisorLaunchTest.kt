// SPDX-License-Identifier: GPL-3.0-only
// This file is part of the Elektron DEX line, see LICENSE-GPL-3.0 and doc-elektron/concept-elektron-dex.md.

package org.elektronnet.mobile.kdf

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class KdfSupervisorLaunchTest {
    @Test
    fun passesConfigViaEnvironmentAndNotPositionalCliArgument() {
        val bin = File("/app/lib/arm64/libkdfbin.so")
        val tmpDir = File("/app/files/kdf/tmp")
        val confFile = File("/app/files/kdf/MM2.json")

        assertEquals(listOf(bin.absolutePath), KdfSupervisor.command(bin))
        val env = KdfSupervisor.environment(tmpDir, confFile)
        assertEquals(tmpDir.absolutePath, env["TMPDIR"])
        assertEquals(confFile.absolutePath, env["MM_CONF_PATH"])
    }
}

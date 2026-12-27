package io.legado.app.ci

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DistributionSigningContractTest {
    @Test fun dualChannelBuildNeverAssignsTheFormalKeyToDebug() {
        val file = generateSequence(File(requireNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .map { File(it, "app/build.gradle") }.first(File::isFile)
        val source = file.readText()
        val release = source.substringAfter("        release {").substringBefore("        debug {")
        val debug = source.substringAfter("        debug {").substringBefore("    flavorDimensions")
        assertTrue(release.contains("signingConfig = signingConfigs.myConfig"))
        assertTrue(debug.contains("signingConfig = signingConfigs.getByName('debug')"))
        assertFalse(debug.contains("signingConfigs.myConfig"))
    }
}

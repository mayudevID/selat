package com.ppm.selat.core.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainBoundaryTest {
    @Test
    fun domainSourceHasNoPlatformOrInfrastructureImports() {
        val domainRoot = File("src/main/java/com/ppm/selat/core/domain")
        assertTrue("Domain source directory must exist", domainRoot.isDirectory)
        val forbiddenImports = listOf(
            "import android.",
            "import androidx.",
            "import com.google.firebase.",
            "import com.google.gson.",
            "import retrofit2.",
            "import okhttp3.",
            "import com.ppm.selat.core.data.",
            "import com.ppm.selat.core.utils.",
        )

        val violations = domainRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    if (forbiddenImports.any(line.trim()::startsWith)) "${file.path}:${index + 1}: $line" else null
                }
            }
            .toList()

        assertTrue("Domain boundary violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }
}

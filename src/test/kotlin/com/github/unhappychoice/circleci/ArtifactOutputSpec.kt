package com.github.unhappychoice.circleci

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.spekframework.spek2.Spek
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

object ArtifactOutputSpec : Spek({
    group("the README artifact download output") {
        val directory by memoized(
            factory = { Files.createTempDirectory("artifact-output") },
            destructor = { it.toFile().deleteRecursively() }
        )
        val destination by memoized { directory.resolve("junit.xml") }

        test("copies the artifact to a fresh file") {
            copyArtifact(destination)

            assertEquals("<testsuite/>", Files.readString(destination))
        }

        test("preserves an existing file") {
            Files.writeString(destination, "original")

            assertThrows(FileAlreadyExistsException::class.java) { copyArtifact(destination) }
            assertEquals("original", Files.readString(destination))
        }

        test("preserves a symbolic link and its target contents") {
            val target = Files.writeString(directory.resolve("target.xml"), "original")
            Files.createSymbolicLink(destination, target.fileName)

            assertThrows(FileAlreadyExistsException::class.java) { copyArtifact(destination) }
            assertTrue(Files.isSymbolicLink(destination))
            assertEquals(target.fileName, Files.readSymbolicLink(destination))
            assertEquals("original", Files.readString(target))
        }
    }
})

private fun copyArtifact(destination: Path) {
    "<testsuite/>".byteInputStream().use { input ->
        Files.newOutputStream(destination, CREATE_NEW, WRITE).use { output ->
            input.copyTo(output)
        }
    }
}

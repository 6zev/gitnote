package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.manager.SecretMigrationAction
import io.github.wiiznokes.gitnote.manager.secretMigrationAction
import kotlin.test.Test
import kotlin.test.assertEquals

class SecretMigrationTest {

    @Test
    fun noPlaintextNothingToDo() {
        assertEquals(
            SecretMigrationAction.Nothing,
            secretMigrationAction("", "", null)
        )
        assertEquals(
            SecretMigrationAction.Nothing,
            secretMigrationAction("", "cipher", "secret")
        )
    }

    @Test
    fun plaintextOnlyIsEncryptedThenCleared() {
        assertEquals(
            SecretMigrationAction.EncryptAndClear,
            secretMigrationAction("secret", "", null)
        )
    }

    @Test
    fun crashAfterEncryptOnlyClearsPlaintext() {
        assertEquals(
            SecretMigrationAction.ClearPlaintext,
            secretMigrationAction("secret", "cipher", "secret")
        )
    }

    @Test
    fun staleOrCorruptCiphertextNeverWinsOverPlaintext() {
        assertEquals(
            SecretMigrationAction.ReEncryptAndClear,
            secretMigrationAction("secret", "cipher", "other")
        )
        assertEquals(
            SecretMigrationAction.ReEncryptAndClear,
            secretMigrationAction("secret", "cipher", null)
        )
    }
}

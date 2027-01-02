package com.fightedu

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fightedu.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 1.1 (şema 3) kullanıcılarının hesap ve ilerlemesi 1.2'ye (şema 4) geçerken korunur. */
@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun `3'ten 4'e geçişte veri korunur ve yeni alanlar varsayılan alır`() {
        helper.createDatabase(DB, 3).use { db ->
            db.execSQL(
                "INSERT INTO users (id, name, email, passwordHash, passwordSalt, isGuest, createdAt) " +
                    "VALUES (1, 'Ali', 'ali@ornek.com', 'aGFzaA==', 'dHV6', 0, 1000)",
            )
            db.execSQL(
                "INSERT INTO user_plan (userId, sportId, daysMask, reminderEnabled, reminderHour, voiceCoach, vibration) " +
                    "VALUES (1, 'boxing', 127, 1, 19, 1, 0)",
            )
            db.execSQL("INSERT INTO completed_sessions (userId, sportId, sessionKey, completedAt) VALUES (1, 'boxing', 'day_1', 5)")
            db.execSQL("INSERT INTO activity_days (userId, epochDay) VALUES (1, 20000)")
        }

        helper.runMigrationsAndValidate(DB, 4, true).use { db ->
            db.query("SELECT email, passwordIterations FROM users WHERE id = 1").use { c ->
                c.moveToFirst()
                assertEquals("ali@ornek.com", c.getString(0))
                assertEquals("eski özetler eski güçte işaretlenir", 60_000, c.getInt(1))
            }
            db.query("SELECT sportId, reminderHour, vibration, healthSync FROM user_plan WHERE userId = 1").use { c ->
                c.moveToFirst()
                assertEquals("boxing", c.getString(0))
                assertEquals(19, c.getInt(1))
                assertEquals(0, c.getInt(2))
                assertEquals("sağlık aktarımı kendiliğinden açılmaz", 0, c.getInt(3))
            }
            db.query("SELECT COUNT(*) FROM completed_sessions").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM workout_sessions").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}

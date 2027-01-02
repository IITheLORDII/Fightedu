package com.fightedu.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        UserEntity::class,
        UserPlanEntity::class,
        CompletedSessionEntity::class,
        ActivityDayEntity::class,
        WorkoutSessionEntity::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [
        // 3 -> 4: şifre özeti gücü, sağlık aktarımı ayarı ve antrenman günlüğü (veri korunur)
        AutoMigration(from = 3, to = 4),
    ],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun planDao(): PlanDao
    abstract fun progressDao(): ProgressDao
    abstract fun activityDao(): ActivityDao
    abstract fun workoutDao(): WorkoutDao

    companion object {
        const val VERSION = 4
        const val NAME = "fightedu.db"

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                // 1 -> 2 (haftalık takvimden sıralı günlere) ve 2 -> 3 (hesaplar) yayın öncesiydi; bu çok eski
                // sürümlerden gelen veri taşınmaz. 3 ve sonrası her zaman korunarak taşınır.
                .fallbackToDestructiveMigrationFrom(1, 2)
                .build()
    }
}

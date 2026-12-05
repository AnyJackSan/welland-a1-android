package com.welland.a1.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class ScaleDatabase(context: Context, name: String) : SQLiteOpenHelper(context, name, null, 1) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE profiles (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                age INTEGER NOT NULL CHECK (age BETWEEN 1 AND 120),
                sex TEXT NOT NULL CHECK (sex IN ('MALE', 'FEMALE')),
                height_cm INTEGER NOT NULL CHECK (height_cm BETWEEN 30 AND 250)
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE app_settings (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                mode TEXT NOT NULL CHECK (mode IN ('INDIVIDUAL', 'FAMILY')),
                active_profile_id TEXT REFERENCES profiles(id),
                individual_profile_id TEXT REFERENCES profiles(id),
                hc_enabled INTEGER NOT NULL CHECK (hc_enabled IN (0, 1)),
                hc_owner_id TEXT REFERENCES profiles(id),
                CHECK (mode != 'INDIVIDUAL' OR active_profile_id IS individual_profile_id),
                CHECK (hc_enabled = 0 OR (
                    mode = 'INDIVIDUAL' AND hc_owner_id IS NOT NULL
                    AND hc_owner_id IS individual_profile_id
                ))
            )
            """.trimIndent(),
        )
        db.execSQL("INSERT INTO app_settings (id, mode, hc_enabled) VALUES (1, 'INDIVIDUAL', 0)")
        db.execSQL(
            """
            CREATE TABLE measurements (
                id TEXT PRIMARY KEY NOT NULL,
                profile_id TEXT NOT NULL REFERENCES profiles(id),
                epoch_millis INTEGER NOT NULL,
                local_date TEXT NOT NULL,
                zone_id TEXT NOT NULL,
                zone_offset_seconds INTEGER NOT NULL,
                weight_kg REAL NOT NULL CHECK (weight_kg > 0),
                body_fat_percent REAL CHECK (body_fat_percent BETWEEN 0 AND 100),
                bmi REAL,
                impedance_ohm REAL,
                raw_impedance TEXT NOT NULL,
                algorithm TEXT,
                algorithm_type INTEGER,
                normalized_impedance TEXT NOT NULL,
                weight_sync INTEGER NOT NULL CHECK (weight_sync IN (0, 1, 2)),
                fat_sync INTEGER NOT NULL CHECK (fat_sync IN (0, 1, 2)),
                CHECK (fat_sync = 0 OR body_fat_percent IS NOT NULL)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX measurement_history ON measurements(profile_id, local_date, epoch_millis)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("No database migration from $oldVersion to $newVersion")
    }
}

package com.georgevina.souschef

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File

// Keep onboarding, saved sessions and device surfaces out of the real kitchen.
internal class FixtureApplication(base: Application, val source: HouseholdKey) : Application(), AutoCloseable {
    private val prefix = "screen-test-${newId()}"
    private val root = File(base.cacheDir, prefix)
    private val names = mutableSetOf<String>()

    init {
        check(!base.getDatabasePath(source.database).exists())
        check(root.mkdir())
        attachBaseContext(base)
    }

    override fun getApplicationContext(): Context = this
    override fun getNoBackupFilesDir() = root
    override fun getDatabasePath(name: String) =
        if (name == source.database) super.getDatabasePath(name) else File(root, name)
    // Application delegates database opens to its base context. Route both
    // overloads explicitly so returning to "local" cannot open the real kitchen.
    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
        baseContext.openOrCreateDatabase(getDatabasePath(name).absolutePath, mode, factory)
    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
                                      errorHandler: DatabaseErrorHandler?) =
        baseContext.openOrCreateDatabase(getDatabasePath(name).absolutePath, mode, factory, errorHandler)
    override fun deleteDatabase(name: String) = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    override fun getSystemService(name: String): Any? =
        if (name == Context.APPWIDGET_SERVICE) null else super.getSystemService(name)
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        val isolated = "$prefix-$name"
        names.add(isolated)
        return super.getSharedPreferences(isolated, mode)
    }

    fun open(models: ViewModelStore, effects: KitchenEffects = KitchenEffects({}, {}, {}, {})): Kitchen {
        val app = this
        val factory = viewModelFactory {
            initializer { Kitchen(app, CompanionServer(app), effects, source) }
        }
        return ViewModelProvider(models, factory)[Kitchen::class.java]
    }

    override fun close() {
        baseContext.deleteDatabase(source.database)
        names.forEach { baseContext.deleteSharedPreferences(it) }
        root.deleteRecursively()
    }
}

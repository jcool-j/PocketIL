package io.github.jcool_j.pocketil.transit.build;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

/** Android backend for the shared pack builder. The same builder code runs on a
 * desktop JVM against JDBC, which is how it is checked against the pipeline. */
public final class AndroidDb implements TransitPackBuilder.Db {
    private final SQLiteDatabase db;

    public AndroidDb(SQLiteDatabase db) {
        this.db = db;
    }

    public void exec(String sql) {
        db.execSQL(sql);
    }

    public TransitPackBuilder.Stmt prepare(String sql) {
        final SQLiteStatement statement = db.compileStatement(sql);
        return new TransitPackBuilder.Stmt() {
            public void bindLong(int i, long v) { statement.bindLong(i, v); }
            public void bindString(int i, String v) { statement.bindString(i, v); }
            public void bindDouble(int i, double v) { statement.bindDouble(i, v); }
            public void bindBlob(int i, byte[] v) { statement.bindBlob(i, v); }
            public void bindNull(int i) { statement.bindNull(i); }
            public void execute() { statement.executeInsert(); }
            public void clear() { statement.clearBindings(); }
        };
    }

    public void begin() { db.beginTransaction(); }
    public void markSuccess() { db.setTransactionSuccessful(); }
    public void commit() { db.endTransaction(); }

    public String integrityCheck() {
        try (Cursor cursor = db.rawQuery("PRAGMA integrity_check", null)) {
            return cursor.moveToFirst() ? cursor.getString(0) : "?";
        }
    }

    public void close() { db.close(); }
}

package com.trackr.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * SQLite on the phone. All money is integer paise; all times are epoch milliseconds. Same tables as
 * backend/app/db.py without the device column: one person per phone. Real data and demo data live in
 * separate files, so the demo can never mix with real payments.
 */
public final class Db extends SQLiteOpenHelper {
    private static final String[] SCHEMA = {
            "CREATE TABLE settings (id INTEGER PRIMARY KEY CHECK (id = 1), lang TEXT NOT NULL DEFAULT 'en', "
                    + "monthly_target INTEGER, nudges_on INTEGER NOT NULL DEFAULT 1, notify_on INTEGER NOT NULL DEFAULT 1)",
            "INSERT INTO settings(id) VALUES (1)",
            "CREATE TABLE category_targets (category TEXT PRIMARY KEY, target INTEGER NOT NULL)",
            "CREATE TABLE payments (id INTEGER PRIMARY KEY AUTOINCREMENT, amount INTEGER NOT NULL, paid_total INTEGER, merchant TEXT NOT NULL, "
                    + "upi_id TEXT, ref_no TEXT, paid_ms INTEGER NOT NULL, category TEXT, category_prob REAL, "
                    + "needs_review INTEGER NOT NULL DEFAULT 0, is_online INTEGER, impulse REAL, lat REAL, lon REAL, "
                    + "place TEXT, source TEXT NOT NULL DEFAULT 'sms', created_ms INTEGER NOT NULL)",
            "CREATE UNIQUE INDEX payments_ref ON payments(ref_no) WHERE ref_no IS NOT NULL",
            "CREATE INDEX payments_time ON payments(paid_ms)",
            "CREATE TABLE merchant_labels (merchant_key TEXT PRIMARY KEY, category TEXT NOT NULL)",
            "CREATE TABLE nudges (id INTEGER PRIMARY KEY AUTOINCREMENT, moment TEXT NOT NULL, line TEXT NOT NULL, "
                    + "strength TEXT NOT NULL, source TEXT NOT NULL, created_ms INTEGER NOT NULL)",
            "CREATE TABLE nudge_events (id INTEGER PRIMARY KEY AUTOINCREMENT, line TEXT NOT NULL, moment TEXT, app TEXT, "
                    + "action TEXT NOT NULL, saved INTEGER NOT NULL DEFAULT 0, created_ms INTEGER NOT NULL)",
            "CREATE TABLE alerts (month TEXT NOT NULL, level INTEGER NOT NULL, created_ms INTEGER NOT NULL, "
                    + "PRIMARY KEY (month, level))",
            "CREATE TABLE bills (id INTEGER PRIMARY KEY AUTOINCREMENT, status TEXT NOT NULL, job_id TEXT, merchant TEXT, "
                    + "bill_date TEXT, discount INTEGER NOT NULL DEFAULT 0, delivery_fee INTEGER NOT NULL DEFAULT 0, "
                    + "other_fees INTEGER NOT NULL DEFAULT 0, food_tax INTEGER NOT NULL DEFAULT 0, "
                    + "alcohol_tax INTEGER NOT NULL DEFAULT 0, tip INTEGER NOT NULL DEFAULT 0, grand_total INTEGER, "
                    + "doubtful_json TEXT NOT NULL DEFAULT '[]', payment_id INTEGER, error TEXT, created_ms INTEGER NOT NULL)",
            "CREATE TABLE bill_items (id INTEGER PRIMARY KEY AUTOINCREMENT, bill_id INTEGER NOT NULL, name TEXT NOT NULL, "
                    + "qty REAL NOT NULL DEFAULT 1, line_total INTEGER NOT NULL, label TEXT, label_prob REAL)",
            "CREATE TABLE splits (id INTEGER PRIMARY KEY AUTOINCREMENT, bill_id INTEGER NOT NULL, people_json TEXT NOT NULL, "
                    + "result_json TEXT NOT NULL, created_ms INTEGER NOT NULL)",
    };
    static final String[] TABLES = {"category_targets", "payments", "merchant_labels", "nudges", "nudge_events",
            "alerts", "bills", "bill_items", "splits"};

    private static Db real, demo;
    public final boolean isDemo;

    private Db(Context c, String name, boolean isDemo) {
        super(c.getApplicationContext(), name, null, 2);
        this.isDemo = isDemo;
    }

    /** Real data: SMS payments always go here, whatever the screen shows. */
    public static synchronized Db real(Context c) {
        if (real == null) real = new Db(c, "trackr.db", false);
        return real;
    }

    public static synchronized Db demo(Context c) {
        if (demo == null) demo = new Db(c, "trackr_demo.db", true);
        return demo;
    }

    /** What the dashboard shows: the demo copy while demo mode is on. */
    public static Db current(Context c) {
        return Prefs.demoMode(c) ? demo(c) : real(c);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        for (String s : SCHEMA) db.execSQL(s);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        // Version 2: `amount` is what counts as your spending; `paid_total` is what you really paid, once a bill is split.
        if (oldV < 2) db.execSQL("ALTER TABLE payments ADD COLUMN paid_total INTEGER");
    }

    public static long now() {
        return System.currentTimeMillis();
    }

    // ---------- helpers: rows come back as JSON objects with the column names the web page expects ----------

    private static String[] args(Object... a) {
        String[] out = new String[a.length];
        for (int i = 0; i < a.length; i++) out[i] = a[i] == null ? null : String.valueOf(a[i]);
        return out;
    }

    static JSONObject row(Cursor c) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < c.getColumnCount(); i++) {
                String k = c.getColumnName(i);
                switch (c.getType(i)) {
                    case Cursor.FIELD_TYPE_NULL: o.put(k, JSONObject.NULL); break;
                    case Cursor.FIELD_TYPE_INTEGER: o.put(k, c.getLong(i)); break;
                    case Cursor.FIELD_TYPE_FLOAT: o.put(k, c.getDouble(i)); break;
                    default: o.put(k, c.getString(i));
                }
            }
        } catch (JSONException ignored) {
            // column names are plain
        }
        return o;
    }

    public List<JSONObject> all(String sql, Object... a) {
        List<JSONObject> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(sql, args(a))) {
            while (c.moveToNext()) out.add(row(c));
        }
        return out;
    }

    public JSONObject one(String sql, Object... a) {
        try (Cursor c = getReadableDatabase().rawQuery(sql, args(a))) {
            return c.moveToFirst() ? row(c) : null;
        }
    }

    public long scalar(String sql, Object... a) {
        try (Cursor c = getReadableDatabase().rawQuery(sql, args(a))) {
            return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : 0;
        }
    }

    /** Binds Java values with their real SQLite types (numbers stay numbers). */
    public void exec(String sql, Object... a) {
        getWritableDatabase().execSQL(sql, a);
    }

    public long insert(String table, ContentValues v) {
        return getWritableDatabase().insertOrThrow(table, null, v);
    }

    /** INSERT OR IGNORE; returns true if a row was added. */
    public boolean insertIgnore(String table, ContentValues v) {
        return getWritableDatabase().insertWithOnConflict(table, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1;
    }

    public JSONObject settings() {
        return one("SELECT * FROM settings WHERE id=1");
    }

    /** "Delete my data": every personal row on this phone, and the settings back to defaults. */
    public void wipe() {
        SQLiteDatabase w = getWritableDatabase();
        w.beginTransaction();
        try {
            for (String t : TABLES) w.execSQL("DELETE FROM " + t);
            w.execSQL("UPDATE settings SET lang='en', monthly_target=NULL, nudges_on=1, notify_on=1 WHERE id=1");
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
    }
}

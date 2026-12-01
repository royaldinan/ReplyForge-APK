package id.replyforge.agent;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Local-first SQLite database for ReplyForge (Schema v4).
 * Clean fresh-install state with zero hardcoded sample store data.
 */
public class ReplyForgeDb extends SQLiteOpenHelper {

    private static final String TAG = "ReplyForgeDb";
    private static final String DATABASE_NAME = "replyforge_standalone.db";
    private static final int DATABASE_VERSION = 4;

    private static ReplyForgeDb instance;

    public static synchronized ReplyForgeDb getInstance(Context context) {
        if (instance == null) {
            instance = new ReplyForgeDb(context.getApplicationContext());
        }
        return instance;
    }

    private ReplyForgeDb(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS products (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "sku TEXT UNIQUE NOT NULL, " +
                "name TEXT NOT NULL, " +
                "aliases TEXT NOT NULL DEFAULT '[]', " +
                "unit TEXT NOT NULL DEFAULT 'pcs', " +
                "price INTEGER NOT NULL, " +
                "hpp INTEGER NOT NULL, " +
                "stock INTEGER NOT NULL, " +
                "capacity INTEGER NOT NULL DEFAULT 100, " +
                "max_order_normal INTEGER NOT NULL DEFAULT 15, " +
                "updated_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS orders (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "code TEXT UNIQUE NOT NULL, " +
                "buyer TEXT NOT NULL, " +
                "channel TEXT NOT NULL DEFAULT 'whatsapp', " +
                "thread_id TEXT NOT NULL DEFAULT '', " +
                "items TEXT NOT NULL DEFAULT '[]', " +
                "total INTEGER NOT NULL, " +
                "status TEXT NOT NULL DEFAULT 'reserved', " +
                "source TEXT NOT NULL DEFAULT 'chat', " +
                "missing_fields TEXT NOT NULL DEFAULT '[]', " +
                "address_note TEXT NOT NULL DEFAULT '', " +
                "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS messages (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "thread_id TEXT NOT NULL, " +
                "buyer TEXT NOT NULL, " +
                "channel TEXT NOT NULL DEFAULT 'whatsapp', " +
                "direction TEXT NOT NULL, " +
                "text TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS threads (" +
                "id TEXT PRIMARY KEY, " +
                "buyer TEXT NOT NULL, " +
                "channel TEXT NOT NULL DEFAULT 'whatsapp', " +
                "paused INTEGER NOT NULL DEFAULT 0, " +
                "last_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS settings (" +
                "key TEXT PRIMARY KEY, " +
                "value TEXT NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS anomaly_alerts (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "thread_id TEXT NOT NULL, " +
                "buyer TEXT NOT NULL, " +
                "channel TEXT NOT NULL DEFAULT 'whatsapp', " +
                "kind TEXT NOT NULL, " +
                "severity TEXT NOT NULL DEFAULT 'high', " +
                "title TEXT NOT NULL, " +
                "reason TEXT NOT NULL, " +
                "message_text TEXT NOT NULL, " +
                "requested_qty INTEGER NOT NULL DEFAULT 0, " +
                "sku TEXT, " +
                "status TEXT NOT NULL DEFAULT 'open', " +
                "created_at INTEGER NOT NULL)");

        initCleanSettings(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 3) {
            try {
                db.execSQL("ALTER TABLE orders ADD COLUMN thread_id TEXT NOT NULL DEFAULT ''");
            } catch (Exception ignored) {}
        }
        if (oldVersion < 4) {
            setSettingIfMissing(db, "storeCity", "");
            setSettingIfMissing(db, "shopeeHandle", "");
            setSettingIfMissing(db, "use_whatsapp", "1");
            setSettingIfMissing(db, "use_shopee", "1");
            setSettingIfMissing(db, "wa_last_signal_at", "0");
            setSettingIfMissing(db, "shopee_last_signal_at", "0");
            try (Cursor c = db.rawQuery("SELECT value FROM settings WHERE key = 'model'", null)) {
                if (c.moveToNext() && "gemini-3.8-flash".equals(c.getString(0))) {
                    setSettingInternal(db, "model", "gemini-2.5-flash");
                }
            } catch (Exception ignored) {}
        }
    }

    private void initCleanSettings(SQLiteDatabase db) {
        setSettingInternal(db, "storeName", "");
        setSettingInternal(db, "category", "");
        setSettingInternal(db, "storeCity", "");
        setSettingInternal(db, "cutoff", "16.00");
        setSettingInternal(db, "bankAccount", "");
        setSettingInternal(db, "shopeeHandle", "");
        setSettingInternal(db, "tone", "santai");
        setSettingInternal(db, "mode", "autopilot");
        setSettingInternal(db, "model", "gemini-2.5-flash");
        setSettingInternal(db, "baseUrl", "https://generativelanguage.googleapis.com/v1beta/openai");
        setSettingInternal(db, "apiKey", "");
        setSettingInternal(db, "use_whatsapp", "1");
        setSettingInternal(db, "use_shopee", "1");
        setSettingInternal(db, "wa_last_signal_at", "0");
        setSettingInternal(db, "shopee_last_signal_at", "0");
        setSettingInternal(db, "onboarding_completed", "0");
        setSettingInternal(db, "tutorial_shown", "0");
    }

    private void setSettingInternal(SQLiteDatabase db, String key, String val) {
        ContentValues cv = new ContentValues();
        cv.put("key", key);
        cv.put("value", val != null ? val : "");
        db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private void setSettingIfMissing(SQLiteDatabase db, String key, String val) {
        ContentValues cv = new ContentValues();
        cv.put("key", key);
        cv.put("value", val != null ? val : "");
        db.insertWithOnConflict("settings", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    private void insertProductInternal(SQLiteDatabase db, String sku, String name, String aliases,
                                       String unit, int price, int hpp, int stock, int cap, int maxOrder, long now) {
        ContentValues cv = new ContentValues();
        cv.put("sku", sku);
        cv.put("name", name);
        cv.put("aliases", aliases);
        cv.put("unit", unit);
        cv.put("price", price);
        cv.put("hpp", hpp);
        cv.put("stock", Math.max(0, stock));
        cv.put("capacity", Math.max(cap, Math.max(stock, 100)));
        cv.put("max_order_normal", maxOrder);
        cv.put("updated_at", now);
        db.insertWithOnConflict("products", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized JSONArray listProducts() {
        JSONArray arr = new JSONArray();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, sku, name, aliases, unit, price, hpp, stock, capacity, max_order_normal FROM products ORDER BY id ASC",
                null)) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getInt(0));
                o.put("sku", c.getString(1));
                o.put("name", c.getString(2));
                o.put("aliases", new JSONArray(c.getString(3)));
                o.put("unit", c.getString(4));
                o.put("price", c.getInt(5));
                o.put("hpp", c.getInt(6));
                o.put("stock", c.getInt(7));
                o.put("capacity", c.getInt(8));
                o.put("max_order_normal", c.getInt(9));
                arr.put(o);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error listing products", e);
        }
        return arr;
    }

    public synchronized JSONObject adjustStock(String sku, int delta) {
        if (sku == null || sku.trim().isEmpty()) return null;
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT stock, capacity FROM products WHERE sku = ?", new String[]{sku})) {
            if (c.moveToNext()) {
                int current = c.getInt(0);
                int cap = c.getInt(1);
                int next = Math.max(0, current + delta);
                int nextCap = Math.max(cap, next);
                ContentValues cv = new ContentValues();
                cv.put("stock", next);
                cv.put("capacity", nextCap);
                cv.put("updated_at", System.currentTimeMillis());
                db.update("products", cv, "sku = ?", new String[]{sku});
            }
        } catch (Exception e) {
            Log.e(TAG, "Error adjusting stock", e);
        }
        return getProductBySku(sku);
    }

    public synchronized JSONObject getProductBySku(String sku) {
        if (sku == null || sku.trim().isEmpty()) return null;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, sku, name, aliases, unit, price, hpp, stock, capacity, max_order_normal FROM products WHERE sku = ?",
                new String[]{sku})) {
            if (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getInt(0));
                o.put("sku", c.getString(1));
                o.put("name", c.getString(2));
                o.put("aliases", new JSONArray(c.getString(3)));
                o.put("unit", c.getString(4));
                o.put("price", c.getInt(5));
                o.put("hpp", c.getInt(6));
                o.put("stock", c.getInt(7));
                o.put("capacity", c.getInt(8));
                o.put("max_order_normal", c.getInt(9));
                return o;
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getProductBySku", e);
        }
        return null;
    }

    public synchronized boolean addProduct(String sku, String name, int price, int hpp, int stock, String unit) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        String safeUnit = (unit != null && !unit.trim().isEmpty()) ? unit.trim() : "pcs";
        String aliases = buildSmartAliases(name, sku).toString();
        int cap = Math.max(stock * 2, 100);
        insertProductInternal(db, sku.trim(), name.trim(), aliases, safeUnit,
                Math.max(0, price), Math.max(0, hpp), Math.max(0, stock), cap, 15, now);
        return true;
    }

    public synchronized boolean updateProduct(String oldSku, String newSku, String name, int price, int hpp, int stock, String unit) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        String safeSku = (newSku != null && !newSku.trim().isEmpty()) ? newSku.trim() : oldSku;
        String safeUnit = (unit != null && !unit.trim().isEmpty()) ? unit.trim() : "pcs";
        String aliases = buildSmartAliases(name, safeSku).toString();
        if (!oldSku.equals(safeSku)) {
            db.delete("products", "sku = ?", new String[]{oldSku});
            insertProductInternal(db, safeSku, name.trim(), aliases, safeUnit,
                    Math.max(0, price), Math.max(0, hpp), Math.max(0, stock), Math.max(stock * 2, 100), 15, now);
            return true;
        }
        ContentValues cv = new ContentValues();
        cv.put("name", name.trim());
        cv.put("aliases", aliases);
        cv.put("unit", safeUnit);
        cv.put("price", Math.max(0, price));
        cv.put("hpp", Math.max(0, hpp));
        cv.put("stock", Math.max(0, stock));
        cv.put("capacity", Math.max(stock * 2, 100));
        cv.put("updated_at", now);
        db.update("products", cv, "sku = ?", new String[]{oldSku});
        return true;
    }

    public synchronized void deleteProduct(String sku) {
        if (sku == null || sku.trim().isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.delete("products", "sku = ?", new String[]{sku});
    }

    private static JSONArray buildSmartAliases(String name, String sku) {
        JSONArray aliases = new JSONArray();
        if (name == null) name = "";
        String lowerName = name.toLowerCase(Locale.ROOT).trim();
        if (!lowerName.isEmpty()) aliases.put(lowerName);
        if (sku != null && !sku.trim().isEmpty()) aliases.put(sku.toLowerCase(Locale.ROOT).trim());
        String[] parts = lowerName.split("\\s+");
        if (parts.length > 1) {
            aliases.put(parts[0] + " " + parts[1]);
        }
        if (parts.length > 0 && parts[0].length() >= 3) {
            aliases.put(parts[0]);
        }
        return aliases;
    }

    public synchronized int importProductsFromCsv(String csvData) {
        if (csvData == null || csvData.trim().isEmpty()) return 0;
        String cleanData = csvData.replace("\uFEFF", "").trim();
        String[] lines = cleanData.split("\\r?\\n");
        if (lines.length < 2) return 0;

        char delimiter = detectCsvDelimiter(lines[0]);
        List<String> headers = parseCsvLine(lines[0], delimiter);
        int idxSku = -1, idxName = -1, idxPrice = -1, idxHpp = -1, idxStock = -1, idxUnit = -1;

        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i).toLowerCase(Locale.ROOT).trim();
            if (h.contains("sku") || h.contains("kode")) idxSku = i;
            else if (h.contains("nama") || h.contains("name") || h.contains("produk") || h.contains("barang")) idxName = i;
            else if (h.contains("harga") || h.contains("price") || h.contains("jual")) idxPrice = i;
            else if (h.contains("hpp") || h.contains("modal")) idxHpp = i;
            else if (h.contains("stok") || h.contains("stock") || h.contains("qty")) idxStock = i;
            else if (h.contains("unit") || h.contains("satuan")) idxUnit = i;
        }

        if (idxName == -1 && headers.size() > 1) idxName = 1;
        if (idxPrice == -1 && headers.size() > 2) idxPrice = 2;
        if (idxHpp == -1 && headers.size() > 3) idxHpp = 3;
        if (idxStock == -1 && headers.size() > 4) idxStock = 4;
        if (idxUnit == -1 && headers.size() > 5) idxUnit = 5;

        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        int importedCount = 0;

        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            List<String> cols = parseCsvLine(line, delimiter);
            if (cols.isEmpty()) continue;

            String name = (idxName >= 0 && idxName < cols.size()) ? cols.get(idxName).trim() : "";
            if (name.isEmpty()) continue;

            String sku = (idxSku >= 0 && idxSku < cols.size()) ? cols.get(idxSku).trim() : "";
            if (sku.isEmpty()) {
                sku = "PRD-" + (1000 + i);
            }

            int price = (idxPrice >= 0 && idxPrice < cols.size()) ? parseNumeric(cols.get(idxPrice)) : 0;
            int hpp = (idxHpp >= 0 && idxHpp < cols.size()) ? parseNumeric(cols.get(idxHpp)) : 0;
            if (hpp == 0 && price > 0) {
                hpp = (int) Math.round(price * 0.7);
            }
            int stock = (idxStock >= 0 && idxStock < cols.size()) ? parseNumeric(cols.get(idxStock)) : 0;
            String unit = (idxUnit >= 0 && idxUnit < cols.size()) ? cols.get(idxUnit).trim().toLowerCase(Locale.ROOT) : "pcs";
            if (unit.isEmpty()) unit = "pcs";

            JSONArray aliases = buildSmartAliases(name, sku);
            int cap = Math.max(stock * 2, 100);
            insertProductInternal(db, sku, name, aliases.toString(), unit, price, hpp, stock, cap, 15, now);
            importedCount++;
        }
        return importedCount;
    }

    private static char detectCsvDelimiter(String headerLine) {
        if (headerLine == null) return ',';
        int commas = 0, semis = 0;
        for (int i = 0; i < headerLine.length(); i++) {
            char c = headerLine.charAt(i);
            if (c == ',') commas++;
            else if (c == ';') semis++;
        }
        return semis > commas ? ';' : ',';
    }

    private static List<String> parseCsvLine(String line, char delimiter) {
        List<String> result = new ArrayList<>();
        if (line == null) return result;
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == delimiter && !inQuotes) {
                result.add(cur.toString().trim().replaceAll("^\"|\"$", ""));
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        result.add(cur.toString().trim().replaceAll("^\"|\"$", ""));
        return result;
    }

    private static int parseNumeric(String s) {
        if (s == null) return 0;
        String trimmed = s.trim();
        if (trimmed.matches("^\\d+\\.0+$")) {
            trimmed = trimmed.substring(0, trimmed.indexOf('.'));
        }
        String clean = trimmed.replaceAll("[^0-9]", "");
        if (clean.isEmpty()) return 0;
        try {
            return Integer.parseInt(clean);
        } catch (Exception e) {
            return 0;
        }
    }

    public synchronized JSONObject insertOrder(String buyer, String channel, String sku, int qty, int price, String status, String note, String threadId) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        String code = "RF-" + new SimpleDateFormat("yyMMdd", Locale.ROOT).format(new Date(now))
                + "-" + String.format(Locale.ROOT, "%04d", (int) (Math.random() * 9000) + 1000);
        JSONArray itemsArr = new JSONArray();
        try {
            JSONObject itemObj = new JSONObject();
            itemObj.put("sku", sku);
            itemObj.put("quantity", qty);
            itemObj.put("price", price);
            itemsArr.put(itemObj);
        } catch (Exception ignored) {}

        ContentValues cv = new ContentValues();
        cv.put("code", code);
        cv.put("buyer", buyer);
        cv.put("channel", channel);
        cv.put("thread_id", threadId != null ? threadId : "");
        cv.put("items", itemsArr.toString());
        cv.put("total", qty * price);
        cv.put("status", status);
        cv.put("source", "chat");
        cv.put("address_note", note != null ? note : "");
        cv.put("created_at", now);
        long id = db.insert("orders", null, cv);
        if (qty > 0 && !"INQUIRY".equals(sku)) {
            adjustStock(sku, -qty);
        }
        return getOrderById((int) id);
    }

    public synchronized boolean hasRecentDuplicateOrder(String threadId, String sku, int qty, long windowMs) {
        if (threadId == null || threadId.isEmpty()) return false;
        long cutoff = System.currentTimeMillis() - windowMs;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT items FROM orders WHERE thread_id = ? AND status = 'reserved' AND created_at >= ? ORDER BY id DESC LIMIT 3",
                new String[]{threadId, String.valueOf(cutoff)})) {
            while (c.moveToNext()) {
                JSONArray items = new JSONArray(c.getString(0));
                if (items.length() > 0) {
                    JSONObject it = items.getJSONObject(0);
                    if (sku.equals(it.optString("sku")) && qty == it.optInt("quantity")) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public synchronized JSONArray listOrders() {
        JSONArray arr = new JSONArray();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, code, buyer, channel, items, total, status, source, missing_fields, address_note, created_at, thread_id FROM orders ORDER BY id DESC",
                null)) {
            while (c.moveToNext()) {
                arr.put(cursorToOrder(c));
            }
        } catch (Exception e) {
            Log.e(TAG, "Error listing orders", e);
        }
        return arr;
    }

    public synchronized JSONObject updateOrderStatus(int id, String status) {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery("SELECT status, items FROM orders WHERE id = ?", new String[]{String.valueOf(id)})) {
            if (c.moveToNext()) {
                String prevStatus = c.getString(0);
                String itemsJson = c.getString(1);
                if ("cancelled".equalsIgnoreCase(status) && !"cancelled".equalsIgnoreCase(prevStatus)) {
                    JSONArray items = new JSONArray(itemsJson);
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject it = items.getJSONObject(i);
                        String sku = it.optString("sku", "");
                        int q = it.optInt("quantity", 0);
                        if (!sku.isEmpty() && !"INQUIRY".equals(sku) && q > 0) {
                            adjustStock(sku, q);
                        }
                    }
                }
                ContentValues cv = new ContentValues();
                cv.put("status", status);
                db.update("orders", cv, "id = ?", new String[]{String.valueOf(id)});
            }
        } catch (Exception e) {
            Log.e(TAG, "Error updating order status", e);
        }
        return getOrderById(id);
    }

    public synchronized JSONObject getOrderById(int id) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, code, buyer, channel, items, total, status, source, missing_fields, address_note, created_at, thread_id FROM orders WHERE id = ?",
                new String[]{String.valueOf(id)})) {
            if (c.moveToNext()) {
                return cursorToOrder(c);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getOrderById", e);
        }
        return null;
    }

    public synchronized JSONObject getActiveOrderByThread(String threadId, String buyer, String channel) {
        SQLiteDatabase db = getReadableDatabase();
        if (threadId != null && !threadId.trim().isEmpty()) {
            try (Cursor c = db.rawQuery(
                    "SELECT id, code, buyer, channel, items, total, status, source, missing_fields, address_note, created_at, thread_id " +
                            "FROM orders WHERE status = 'reserved' AND thread_id = ? ORDER BY id DESC LIMIT 1",
                    new String[]{threadId})) {
                if (c.moveToNext()) return cursorToOrder(c);
            } catch (Exception ignored) {}
        }
        if (buyer != null && !buyer.trim().isEmpty() && channel != null) {
            try (Cursor c = db.rawQuery(
                    "SELECT id, code, buyer, channel, items, total, status, source, missing_fields, address_note, created_at, thread_id " +
                            "FROM orders WHERE status = 'reserved' AND lower(buyer) = lower(?) AND lower(channel) = lower(?) ORDER BY id DESC LIMIT 1",
                    new String[]{buyer.trim(), channel.trim()})) {
                if (c.moveToNext()) return cursorToOrder(c);
            } catch (Exception ignored) {}
        }
        return null;
    }

    public synchronized JSONObject getLatestShopeeOrderForThread(String threadId, String buyer) {
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT id, code, buyer, channel, items, total, status, source, missing_fields, address_note, created_at, thread_id "
                + "FROM orders WHERE channel = 'shopee' ORDER BY id DESC LIMIT 50";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                String oThread = c.getString(11);
                String oBuyer = c.getString(2);
                boolean sameThread = threadId != null && !threadId.isEmpty() && threadId.equalsIgnoreCase(oThread);
                boolean sameBuyer = buyer != null && !buyer.trim().isEmpty() && oBuyer != null
                        && oBuyer.toLowerCase(Locale.ROOT).trim().equals(buyer.toLowerCase(Locale.ROOT).trim());
                if (!sameThread && !sameBuyer) continue;
                return cursorToOrder(c);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getLatestShopeeOrderForThread", e);
        }
        return null;
    }

    private static JSONObject cursorToOrder(Cursor c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", c.getInt(0));
        o.put("code", c.getString(1));
        o.put("buyer", c.getString(2));
        o.put("channel", c.getString(3));
        o.put("items", new JSONArray(c.getString(4)));
        o.put("total", c.getInt(5));
        o.put("status", c.getString(6));
        o.put("source", c.getString(7));
        o.put("missing_fields", new JSONArray(c.getString(8)));
        o.put("address_note", c.getString(9));
        o.put("created_at", c.getLong(10));
        o.put("thread_id", c.getString(11));
        return o;
    }

    public synchronized long insertMessage(String threadId, String buyer, String channel, String direction, String text) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();

        ContentValues cv = new ContentValues();
        cv.put("thread_id", threadId);
        cv.put("buyer", buyer);
        cv.put("channel", channel);
        cv.put("direction", direction);
        cv.put("text", text);
        cv.put("created_at", now);
        long id = db.insert("messages", null, cv);

        ContentValues tc = new ContentValues();
        tc.put("id", threadId);
        tc.put("buyer", buyer);
        tc.put("channel", channel);
        tc.put("last_at", now);
        db.insertWithOnConflict("threads", null, tc, SQLiteDatabase.CONFLICT_IGNORE);
        db.update("threads", tc, "id = ?", new String[]{threadId});

        return id;
    }

    public synchronized boolean isDuplicateRecentIncoming(String threadId, String text, long windowMs) {
        if (threadId == null || text == null) return false;
        long cutoff = System.currentTimeMillis() - windowMs;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT text FROM messages WHERE thread_id = ? AND direction = 'in' AND created_at >= ? ORDER BY id DESC LIMIT 3",
                new String[]{threadId, String.valueOf(cutoff)})) {
            while (c.moveToNext()) {
                if (text.trim().equalsIgnoreCase(c.getString(0).trim())) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public synchronized JSONArray listMessagesByThread(String threadId) {
        JSONArray arr = new JSONArray();
        if (threadId == null || threadId.isEmpty()) return arr;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, thread_id, buyer, channel, direction, text, created_at FROM messages WHERE thread_id = ? ORDER BY id ASC",
                new String[]{threadId})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getInt(0));
                o.put("thread_id", c.getString(1));
                o.put("buyer", c.getString(2));
                o.put("channel", c.getString(3));
                o.put("direction", c.getString(4));
                o.put("text", c.getString(5));
                o.put("created_at", c.getLong(6));
                arr.put(o);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error listing messages by thread", e);
        }
        return arr;
    }

    public synchronized JSONArray getRecentThreadMessages(String threadId, int limit) {
        JSONArray arr = new JSONArray();
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT direction, text, created_at FROM (SELECT direction, text, created_at, id FROM messages WHERE thread_id = ? ORDER BY id DESC LIMIT ?) ORDER BY id ASC";
        try (Cursor c = db.rawQuery(sql, new String[]{threadId, String.valueOf(limit)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("direction", c.getString(0));
                o.put("text", c.getString(1));
                o.put("created_at", c.getLong(2));
                arr.put(o);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting recent thread messages", e);
        }
        return arr;
    }

    public synchronized JSONArray listThreads() {
        JSONArray arr = new JSONArray();
        SQLiteDatabase db = getReadableDatabase();
        String sql = "SELECT t.id, t.buyer, t.channel, t.paused, t.last_at, " +
                "(SELECT m.text FROM messages m WHERE m.thread_id = t.id ORDER BY m.id DESC LIMIT 1) AS last_message, " +
                "(SELECT COUNT(1) FROM anomaly_alerts a WHERE a.thread_id = t.id AND a.status = 'open') AS open_alerts " +
                "FROM threads t ORDER BY t.last_at DESC";
        try (Cursor c = db.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", c.getString(0));
                o.put("buyer", c.getString(1));
                o.put("channel", c.getString(2));
                o.put("paused", c.getInt(3) == 1);
                o.put("last_at", c.getLong(4));
                String lastMsg = c.isNull(5) ? "" : c.getString(5);
                o.put("last_message", lastMsg.isEmpty() ? "Percakapan aktif" : lastMsg);
                o.put("open_alerts", c.getInt(6));
                arr.put(o);
            }
        } catch (Exception e) {
            Log.e(TAG, "Error listing threads", e);
        }
        return arr;
    }

    public synchronized boolean isThreadPaused(String threadId) {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT paused FROM threads WHERE id = ?", new String[]{threadId})) {
            if (c.moveToNext()) {
                return c.getInt(0) == 1;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public synchronized void setThreadPaused(String threadId, String buyer, String channel, boolean paused) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("id", threadId);
        cv.put("buyer", buyer);
        cv.put("channel", channel);
        cv.put("paused", paused ? 1 : 0);
        cv.put("last_at", System.currentTimeMillis());
        db.insertWithOnConflict("threads", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized void addAlert(String threadId, String buyer, String channel, String kind,
                                      String severity, String title, String reason, String msgText,
                                      int requestedQty, String sku) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("thread_id", threadId);
        cv.put("buyer", buyer);
        cv.put("channel", channel);
        cv.put("kind", kind);
        cv.put("severity", severity);
        cv.put("title", title);
        cv.put("reason", reason);
        cv.put("message_text", msgText);
        cv.put("requested_qty", requestedQty);
        cv.put("sku", sku);
        cv.put("status", "open");
        cv.put("created_at", System.currentTimeMillis());
        db.insert("anomaly_alerts", null, cv);
    }

    public synchronized boolean hasOpenReviewAlert(String threadId) {
        if (threadId == null || threadId.isEmpty()) return false;
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM anomaly_alerts WHERE thread_id = ? AND status = 'open' AND kind = 'NEEDS_REVIEW' LIMIT 1",
                new String[]{threadId})) {
            return c.moveToNext();
        } catch (Exception ignored) {}
        return false;
    }

    public synchronized void resolveAlertsForThread(String threadId) {
        if (threadId == null || threadId.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("status", "resolved");
        db.update("anomaly_alerts", cv, "thread_id = ? AND status = 'open'", new String[]{threadId});
    }

    public synchronized JSONObject getSettings() {
        JSONObject o = new JSONObject();
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT key, value FROM settings", null)) {
            while (c.moveToNext()) {
                o.put(c.getString(0), c.getString(1));
            }
        } catch (Exception ignored) {}
        return o;
    }

    public synchronized void setSetting(String key, String val) {
        SQLiteDatabase db = getWritableDatabase();
        setSettingInternal(db, key, val);
    }

    public synchronized boolean isOnboardingCompleted() {
        SQLiteDatabase db = getReadableDatabase();
        try (Cursor c = db.rawQuery("SELECT value FROM settings WHERE key = 'onboarding_completed'", null)) {
            if (c.moveToNext()) {
                return "1".equals(c.getString(0));
            }
        } catch (Exception ignored) {}
        return false;
    }

    public synchronized void setOnboardingCompleted(boolean completed) {
        setSetting("onboarding_completed", completed ? "1" : "0");
    }

    public synchronized void clearChatAndOrderHistory() {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("DELETE FROM messages");
        db.execSQL("DELETE FROM threads");
        db.execSQL("DELETE FROM orders");
        db.execSQL("DELETE FROM anomaly_alerts");
    }

    public synchronized JSONObject getTodayStats() {
        JSONObject stats = new JSONObject();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long startOfDay = cal.getTimeInMillis();

        SQLiteDatabase db = getReadableDatabase();
        int activeThreads = 0;
        int todayOrders = 0;
        int pendingOrders = 0;
        int totalProducts = 0;
        try (Cursor c = db.rawQuery("SELECT COUNT(1) FROM threads", null)) {
            if (c.moveToNext()) activeThreads = c.getInt(0);
        } catch (Exception ignored) {}
        try (Cursor c = db.rawQuery("SELECT COUNT(1) FROM orders WHERE created_at >= ? AND status != 'cancelled'",
                new String[]{String.valueOf(startOfDay)})) {
            if (c.moveToNext()) todayOrders = c.getInt(0);
        } catch (Exception ignored) {}
        try (Cursor c = db.rawQuery("SELECT COUNT(1) FROM orders WHERE status = 'reserved'", null)) {
            if (c.moveToNext()) pendingOrders = c.getInt(0);
        } catch (Exception ignored) {}
        try (Cursor c = db.rawQuery("SELECT COUNT(1) FROM products", null)) {
            if (c.moveToNext()) totalProducts = c.getInt(0);
        } catch (Exception ignored) {}

        try {
            stats.put("activeThreads", activeThreads);
            stats.put("todayOrders", todayOrders);
            stats.put("pendingOrders", pendingOrders);
            stats.put("totalProducts", totalProducts);
        } catch (Exception ignored) {}
        return stats;
    }
}

package id.replyforge.agent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Offline Quick Command parser for the Stock tab.
 */
public final class QuickCommandParser {

    public static final String ACTION_STOCK_ADD = "stock_add";
    public static final String ACTION_STOCK_SUB = "stock_sub";
    public static final String ACTION_PRODUCT_ADD = "product_add";
    public static final String ACTION_NEED_CHOICE = "need_choice";
    public static final String ACTION_ERROR = "error";

    private static final String USAGE =
            "Format tidak dikenali. Contoh: tambah 10 PRD-001 | kurang 2 nama produk | "
                    + "tambah produk Kopi Susu harga 18000 hpp 9000 stok 20 satuan botol";

    private QuickCommandParser() {}

    public static class Result {
        public boolean ok;
        public String message;
        public String action;
        public List<String> candidates;
    }

    public static Result execute(ReplyForgeDb db, String input) {
        if (db == null) return error("Database tidak tersedia.");
        if (input == null || input.trim().isEmpty()) return error(USAGE);

        String cmd = normalize(input);
        String[] tokens = cmd.split(" ");

        String head = tokens[0].toLowerCase(Locale.ROOT);
        if ("tambah".equals(head) && tokens.length >= 2 && "produk".equals(tokens[1].toLowerCase(Locale.ROOT))) {
            return addProductCommand(db, tokens);
        }

        StockCommand stock = parseStockCommand(tokens);
        if (stock != null) return applyStock(db, stock.sku, stock.delta);

        return error(USAGE);
    }

    public static Result executeWithSku(ReplyForgeDb db, String input, String sku) {
        if (db == null) return error("Database tidak tersedia.");
        if (sku == null || sku.trim().isEmpty()) return error("SKU pilihan kosong.");
        if (input == null || input.trim().isEmpty()) return error(USAGE);

        StockCommand stock = parseStockCommand(normalize(input).split(" "));
        if (stock == null) return execute(db, input);
        return applyStock(db, sku.trim(), stock.delta);
    }

    private static StockCommand parseStockCommand(String[] tokens) {
        if (tokens.length == 0) return null;
        String head = tokens[0].toLowerCase(Locale.ROOT);

        if ("tambah".equals(head) || "kurang".equals(head) || "potong".equals(head)) {
            if (tokens.length < 3) return null;
            int qty = positiveInt(tokens[1]);
            if (qty < 0) return null;
            String query = join(tokens, 2, tokens.length).trim();
            if (query.isEmpty()) return null;
            return new StockCommand(query, "tambah".equals(head) ? qty : -qty);
        }

        if ("stok".equals(head)) {
            if (tokens.length < 3) return null;
            int qtyLast = positiveInt(tokens[tokens.length - 1]);
            if (qtyLast > 0) {
                String query = join(tokens, 1, tokens.length - 1).trim();
                if (!query.isEmpty()) return new StockCommand(query, qtyLast);
            }
            int qtyFirst = positiveInt(tokens[1]);
            if (qtyFirst > 0) {
                String query = join(tokens, 2, tokens.length).trim();
                if (!query.isEmpty()) return new StockCommand(query, qtyFirst);
            }
            return null;
        }

        String first = tokens[0];
        if (first.length() > 1 && (first.charAt(0) == '+' || first.charAt(0) == '-')) {
            if (tokens.length < 2) return null;
            int qty = positiveInt(first.substring(1));
            if (qty < 0) return null;
            String query = join(tokens, 1, tokens.length).trim();
            if (query.isEmpty()) return null;
            return new StockCommand(query, first.charAt(0) == '+' ? qty : -qty);
        }
        return null;
    }

    private static Result applyStock(ReplyForgeDb db, String query, int delta) {
        String q = query != null ? query.trim() : "";
        if (q.isEmpty()) return error("Target produk tidak boleh kosong.");

        JSONObject product = db.getProductBySku(q);
        if (product != null) return applyStockToProduct(db, product, delta);

        List<String> candidates = findCandidates(db, q);
        if (candidates.size() == 1) {
            JSONObject matched = db.getProductBySku(candidates.get(0));
            if (matched != null) return applyStockToProduct(db, matched, delta);
        } else if (candidates.size() > 1) {
            Result r = base();
            r.action = ACTION_NEED_CHOICE;
            r.message = "Ditemukan beberapa produk untuk '" + q + "'. Pilih produk yang dimaksud:";
            r.candidates = candidates;
            return r;
        }
        return error("Produk/SKU '" + q + "' tidak ditemukan. Stok tidak berubah.");
    }

    private static Result applyStockToProduct(ReplyForgeDb db, JSONObject product, int delta) {
        String sku = product.optString("sku", "");
        JSONObject updated = db.adjustStock(sku, delta);
        int stock = updated != null ? updated.optInt("stock", -1) : -1;
        String unit = updated != null ? updated.optString("unit", "pcs") : product.optString("unit", "pcs");

        Result r = base();
        r.ok = true;
        r.action = delta >= 0 ? ACTION_STOCK_ADD : ACTION_STOCK_SUB;
        r.message = "Stok " + sku
                + (delta >= 0 ? " bertambah " : " berkurang ")
                + Math.abs(delta) + " " + unit
                + ". Stok sekarang: " + (stock >= 0 ? stock : "-") + ".";
        return r;
    }

    private static List<String> findCandidates(ReplyForgeDb db, String query) {
        List<String> out = new ArrayList<>();
        if (query == null) return out;
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return out;

        JSONArray products = db.listProducts();
        for (int i = 0; i < products.length(); i++) {
            JSONObject p = products.optJSONObject(i);
            if (p == null) continue;
            String sku = p.optString("sku", "");
            String skuLower = sku.toLowerCase(Locale.ROOT);
            String name = p.optString("name", "").toLowerCase(Locale.ROOT);

            boolean match = skuLower.equals(q)
                    || (!skuLower.isEmpty() && skuLower.contains(q))
                    || (!name.isEmpty() && (name.contains(q) || q.contains(name)));

            if (!match) {
                JSONArray aliases = p.optJSONArray("aliases");
                if (aliases != null) {
                    for (int j = 0; j < aliases.length(); j++) {
                        String alias = aliases.optString(j, "").toLowerCase(Locale.ROOT).trim();
                        if (!alias.isEmpty() && (alias.contains(q) || q.contains(alias))) {
                            match = true;
                            break;
                        }
                    }
                }
            }

            if (!match && !name.isEmpty() && q.contains(" ")) {
                String[] words = q.split("\\s+");
                boolean allFound = true;
                for (String word : words) {
                    if (word.isEmpty()) continue;
                    if (!name.contains(word) && !skuLower.contains(word)) {
                        allFound = false;
                        break;
                    }
                }
                if (allFound) match = true;
            }

            if (match && !sku.isEmpty() && !out.contains(sku)) {
                out.add(sku);
            }
        }
        return out;
    }

    private static Result addProductCommand(ReplyForgeDb db, String[] tokens) {
        int hargaIdx = -1, hppIdx = -1, stokIdx = -1, satuanIdx = -1, skuIdx = -1;
        for (int i = 2; i < tokens.length; i++) {
            String t = tokens[i].toLowerCase(Locale.ROOT);
            if (hargaIdx < 0 && "harga".equals(t)) hargaIdx = i;
            else if (hppIdx < 0 && "hpp".equals(t)) hppIdx = i;
            else if (stokIdx < 0 && "stok".equals(t)) stokIdx = i;
            else if (satuanIdx < 0 && "satuan".equals(t)) satuanIdx = i;
            else if (skuIdx < 0 && "sku".equals(t)) skuIdx = i;
        }

        int firstAnchor = firstPositive(hargaIdx, hppIdx, stokIdx, satuanIdx, skuIdx);
        if (firstAnchor <= 2) {
            return error("Nama produk wajib diisi. Contoh: tambah produk Kopi Susu harga 18000 hpp 9000 stok 20 satuan botol");
        }
        if (hargaIdx < 0 || hppIdx < 0 || stokIdx < 0) {
            return error("Format produk butuh 'harga', 'hpp', dan 'stok'.");
        }

        String name = join(tokens, 2, firstAnchor);
        Integer price = parseAmountAt(tokens, hargaIdx + 1);
        Integer hpp = parseAmountAt(tokens, hppIdx + 1);
        Integer stock = parseAmountAt(tokens, stokIdx + 1);

        if (price == null) return error("Nilai 'harga' tidak valid. Contoh: harga 15000");
        if (hpp == null) return error("Nilai 'hpp' tidak valid. Contoh: hpp 6000");
        if (stock == null) return error("Nilai 'stok' tidak valid. Contoh: stok 10");

        String unit = "pcs";
        if (satuanIdx >= 0 && satuanIdx + 1 < tokens.length && !isKeyword(tokens[satuanIdx + 1])) {
            unit = tokens[satuanIdx + 1];
        }

        String sku = (skuIdx >= 0 && skuIdx + 1 < tokens.length && !isKeyword(tokens[skuIdx + 1]))
                ? tokens[skuIdx + 1]
                : "PRD-" + (System.currentTimeMillis() % 10000);

        db.addProduct(sku, name, price, hpp, stock, unit);
        Result r = base();
        r.ok = true;
        r.action = ACTION_PRODUCT_ADD;
        r.message = "Produk '" + name + "' ditambahkan (" + sku + "), stok " + stock + " " + unit + ".";
        return r;
    }

    private static Result base() {
        Result r = new Result();
        r.ok = false;
        r.message = "";
        r.action = ACTION_ERROR;
        r.candidates = new ArrayList<>();
        return r;
    }

    private static Result error(String message) {
        Result r = base();
        r.message = message;
        return r;
    }

    private static String normalize(String input) {
        return input.trim().replaceAll("\\s+", " ");
    }

    private static int positiveInt(String raw) {
        try {
            int v = Integer.parseInt(raw.replaceAll("[^0-9]", ""));
            return v > 0 ? v : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private static Integer parseAmountAt(String[] tokens, int idx) {
        if (idx < 0 || idx >= tokens.length) return null;
        String clean = tokens[idx].toLowerCase(Locale.ROOT)
                .replace("rp", "")
                .replace(".", "")
                .replace(",", "")
                .trim();
        if (clean.isEmpty() || !clean.matches("^\\d+$")) return null;
        try {
            return Integer.valueOf(clean);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String join(String[] tokens, int from, int toExclusive) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < toExclusive; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(tokens[i]);
        }
        return sb.toString().trim();
    }

    private static boolean isKeyword(String token) {
        String t = token.toLowerCase(Locale.ROOT);
        return "harga".equals(t) || "hpp".equals(t) || "stok".equals(t)
                || "satuan".equals(t) || "sku".equals(t) || "produk".equals(t);
    }

    private static int firstPositive(int... values) {
        int best = -1;
        for (int v : values) {
            if (v >= 0 && (best < 0 || v < best)) best = v;
        }
        return best;
    }

    private static final class StockCommand {
        final String sku;
        final int delta;

        StockCommand(String sku, int delta) {
            this.sku = sku;
            this.delta = delta;
        }
    }
}

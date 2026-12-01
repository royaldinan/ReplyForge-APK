package id.replyforge.agent;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class ProductAdapter extends RecyclerView.Adapter<ProductAdapter.ViewHolder> {

    public interface OnProductActionListener {
        void onAdjustStock(String sku, int delta);
        void onEditProduct(JSONObject product);
    }

    private final List<JSONObject> products = new ArrayList<>();
    private final OnProductActionListener listener;

    public ProductAdapter(JSONArray initialProducts, OnProductActionListener listener) {
        this.listener = listener;
        if (initialProducts != null) {
            for (int i = 0; i < initialProducts.length(); i++) {
                JSONObject p = initialProducts.optJSONObject(i);
                if (p != null) products.add(p);
            }
        }
    }

    public void submitList(JSONArray newArray) {
        List<JSONObject> nextList = new ArrayList<>();
        if (newArray != null) {
            for (int i = 0; i < newArray.length(); i++) {
                JSONObject p = newArray.optJSONObject(i);
                if (p != null) nextList.add(p);
            }
        }

        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return products.size();
            }

            @Override
            public int getNewListSize() {
                return nextList.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPos, int newPos) {
                return products.get(oldPos).optString("sku", "")
                        .equals(nextList.get(newPos).optString("sku", ""));
            }

            @Override
            public boolean areContentsTheSame(int oldPos, int newPos) {
                JSONObject a = products.get(oldPos);
                JSONObject b = nextList.get(newPos);
                return a.optString("name", "").equals(b.optString("name", ""))
                        && a.optString("unit", "").equals(b.optString("unit", ""))
                        && a.optInt("price", 0) == b.optInt("price", 0)
                        && a.optInt("hpp", 0) == b.optInt("hpp", 0)
                        && a.optInt("stock", 0) == b.optInt("stock", 0);
            }
        });

        products.clear();
        products.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_product, parent, false);
        UiMotion.attachPressScale(v);
        ViewHolder holder = new ViewHolder(v);
        UiMotion.attachPressScale(holder.btnMinus1);
        UiMotion.attachPressScale(holder.btnPlus1);
        UiMotion.attachPressScale(holder.btnPlus10);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        JSONObject p = products.get(position);
        String sku = p.optString("sku", "");
        String name = p.optString("name", "");
        int price = p.optInt("price", 0);
        int hpp = p.optInt("hpp", 0);
        int stock = p.optInt("stock", 0);
        String unit = p.optString("unit", "pcs");

        Context ctx = holder.itemView.getContext();
        int margin = price > 0 ? (int) Math.round(((price - hpp) / (double) price) * 100.0) : 0;

        holder.tvSku.setText(sku);
        holder.tvName.setText(name);
        holder.tvPrice.setText("Rp" + String.format(Locale.GERMANY, "%,d", price));
        holder.tvMargin.setText("Rp" + String.format(Locale.GERMANY, "%,d", hpp) + " (" + margin + "%)");

        String nextStockLabel = stock <= 0 ? "Habis" : (stock + " " + unit);
        if (sku.equals(holder.boundSku)) {
            UiMotion.setTextWithRoll(holder.tvStock, nextStockLabel);
        } else {
            holder.tvStock.setText(nextStockLabel);
        }
        holder.boundSku = sku;

        if (stock <= 0) {
            holder.tvStock.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_error));
            holder.tvStock.setTextColor(ContextCompat.getColor(ctx, R.color.status_error));
        } else if (stock <= 5) {
            holder.tvStock.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_waiting));
            holder.tvStock.setTextColor(ContextCompat.getColor(ctx, R.color.status_waiting));
        } else {
            holder.tvStock.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_connected));
            holder.tvStock.setTextColor(ContextCompat.getColor(ctx, R.color.status_connected));
        }

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onEditProduct(p);
        });
        holder.btnMinus1.setOnClickListener(v -> {
            if (listener != null) listener.onAdjustStock(sku, -1);
        });
        holder.btnPlus1.setOnClickListener(v -> {
            if (listener != null) listener.onAdjustStock(sku, 1);
        });
        holder.btnPlus10.setOnClickListener(v -> {
            if (listener != null) listener.onAdjustStock(sku, 10);
        });
    }

    @Override
    public int getItemCount() {
        return products.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvSku;
        final TextView tvName;
        final TextView tvStock;
        final TextView tvPrice;
        final TextView tvMargin;
        final Button btnMinus1;
        final Button btnPlus1;
        final Button btnPlus10;
        String boundSku;

        ViewHolder(View itemView) {
            super(itemView);
            tvSku = itemView.findViewById(R.id.tv_prod_sku);
            tvName = itemView.findViewById(R.id.tv_prod_name);
            tvStock = itemView.findViewById(R.id.tv_prod_stock);
            tvPrice = itemView.findViewById(R.id.tv_prod_price);
            tvMargin = itemView.findViewById(R.id.tv_prod_margin);
            btnMinus1 = itemView.findViewById(R.id.btn_step_minus_1);
            btnPlus1 = itemView.findViewById(R.id.btn_step_plus_1);
            btnPlus10 = itemView.findViewById(R.id.btn_step_plus_10);
        }
    }
}

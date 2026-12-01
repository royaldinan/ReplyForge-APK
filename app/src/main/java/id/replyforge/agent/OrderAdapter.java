package id.replyforge.agent;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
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

public class OrderAdapter extends RecyclerView.Adapter<OrderAdapter.ViewHolder> {

    public interface OnOrderActionListener {
        void onConfirmPaid(int orderId);
        void onCancelOrder(int orderId);
        void onShopeeLeadCheckout(JSONObject leadObj);
        void onOpenOrderChat(JSONObject orderObj);
    }

    private final List<JSONObject> orders = new ArrayList<>();
    private final OnOrderActionListener listener;

    public OrderAdapter(JSONArray initialOrders, OnOrderActionListener listener) {
        this.listener = listener;
        if (initialOrders != null) {
            for (int i = 0; i < initialOrders.length(); i++) {
                JSONObject o = initialOrders.optJSONObject(i);
                if (o != null) orders.add(o);
            }
        }
    }

    public void submitList(JSONArray newArray) {
        List<JSONObject> nextList = new ArrayList<>();
        if (newArray != null) {
            for (int i = 0; i < newArray.length(); i++) {
                JSONObject o = newArray.optJSONObject(i);
                if (o != null) nextList.add(o);
            }
        }

        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return orders.size();
            }

            @Override
            public int getNewListSize() {
                return nextList.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPos, int newPos) {
                JSONObject a = orders.get(oldPos);
                JSONObject b = nextList.get(newPos);
                String keyA = a.optInt("id", 0) > 0 ? ("order:" + a.optInt("id")) : ("lead:" + a.optString("thread_id", a.optString("code", "")));
                String keyB = b.optInt("id", 0) > 0 ? ("order:" + b.optInt("id")) : ("lead:" + b.optString("thread_id", b.optString("code", "")));
                return keyA.equals(keyB);
            }

            @Override
            public boolean areContentsTheSame(int oldPos, int newPos) {
                JSONObject a = orders.get(oldPos);
                JSONObject b = nextList.get(newPos);
                return a.optString("status", "").equals(b.optString("status", ""))
                        && a.optInt("total", 0) == b.optInt("total", 0)
                        && a.optString("buyer", "").equals(b.optString("buyer", ""))
                        && a.optString("items", "").equals(b.optString("items", ""))
                        && a.optString("address_note", "").equals(b.optString("address_note", ""));
            }
        });

        orders.clear();
        orders.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_order, parent, false);
        ViewHolder holder = new ViewHolder(v);
        UiMotion.attachPressScale(holder.btnPaid);
        UiMotion.attachPressScale(holder.btnCancel);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        JSONObject o = orders.get(position);
        Context ctx = holder.itemView.getContext();

        int id = o.optInt("id", 0);
        String code = o.optString("code", "LEAD");
        String buyer = o.optString("buyer", "Pembeli");
        String channel = o.optString("channel", "whatsapp");
        int total = o.optInt("total", 0);
        String status = o.optString("status", "reserved");
        String note = o.optString("address_note", "");

        StringBuilder itemsDesc = new StringBuilder();
        JSONArray items = o.optJSONArray("items");
        if (items != null && items.length() > 0) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                if (itemsDesc.length() > 0) itemsDesc.append(", ");
                itemsDesc.append(it.optInt("quantity", 1)).append("x ").append(it.optString("sku", "Produk"));
            }
        } else if (!note.isEmpty()) {
            itemsDesc.append(note);
        }

        boolean isWhatsApp = "whatsapp".equalsIgnoreCase(channel);
        holder.tvCode.setText(code);
        holder.tvBuyer.setText(buyer + " · " + (isWhatsApp ? "WA Business" : "Shopee Seller"));
        holder.tvTotal.setText("lead".equalsIgnoreCase(status) && total <= 0
                ? "Pra-Jual"
                : ("Rp" + String.format(Locale.GERMANY, "%,d", total)));
        holder.tvItems.setText(itemsDesc.length() > 0 ? itemsDesc.toString() : "Percakapan calon pembeli");

        if ("paid".equalsIgnoreCase(status)) {
            holder.tvStatus.setText("Lunas");
            holder.tvStatus.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_connected));
            holder.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_connected));
            holder.llActions.setVisibility(View.GONE);
        } else if ("cancelled".equalsIgnoreCase(status)) {
            holder.tvStatus.setText("Dibatalkan");
            holder.tvStatus.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_neutral));
            holder.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_neutral));
            holder.llActions.setVisibility(View.GONE);
        } else if ("lead".equalsIgnoreCase(status)) {
            holder.tvStatus.setText("Shopee Lead");
            holder.tvStatus.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_shopee));
            holder.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.channel_shopee));
            holder.llActions.setVisibility(View.VISIBLE);
            holder.btnPaid.setText("Potong Stok");
            holder.btnCancel.setText("Buka Chat");
            holder.btnPaid.setOnClickListener(v -> {
                if (listener != null) listener.onShopeeLeadCheckout(o);
            });
            holder.btnCancel.setOnClickListener(v -> {
                if (listener != null) listener.onOpenOrderChat(o);
            });
            return;
        } else {
            holder.tvStatus.setText("Menunggu Bayar");
            holder.tvStatus.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_waiting));
            holder.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_waiting));
            holder.llActions.setVisibility(View.VISIBLE);
            holder.btnPaid.setText("Konfirmasi Lunas");
            holder.btnCancel.setText("Batalkan");
        }

        holder.btnPaid.setOnClickListener(v -> {
            if (listener != null) listener.onConfirmPaid(id);
        });
        holder.btnCancel.setOnClickListener(v -> {
            if (listener != null) listener.onCancelOrder(id);
        });
    }

    @Override
    public int getItemCount() {
        return orders.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvCode;
        final TextView tvStatus;
        final TextView tvBuyer;
        final TextView tvTotal;
        final TextView tvItems;
        final LinearLayout llActions;
        final Button btnPaid;
        final Button btnCancel;

        ViewHolder(View itemView) {
            super(itemView);
            tvCode = itemView.findViewById(R.id.tv_order_code);
            tvStatus = itemView.findViewById(R.id.tv_order_status);
            tvBuyer = itemView.findViewById(R.id.tv_order_buyer);
            tvTotal = itemView.findViewById(R.id.tv_order_total);
            tvItems = itemView.findViewById(R.id.tv_order_items);
            llActions = itemView.findViewById(R.id.ll_order_actions);
            btnPaid = itemView.findViewById(R.id.btn_order_item_paid);
            btnCancel = itemView.findViewById(R.id.btn_order_item_cancel);
        }
    }
}

package id.replyforge.agent;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ThreadAdapter extends RecyclerView.Adapter<ThreadAdapter.ViewHolder> {

    public interface OnThreadClickListener {
        void onThreadClick(String threadId, String buyer, String channel);
    }

    private final List<JSONObject> items = new ArrayList<>();
    private final OnThreadClickListener listener;
    private final SimpleDateFormat timeTodayFormat = new SimpleDateFormat("HH.mm", Locale.ROOT);
    private final SimpleDateFormat dateOlderFormat = new SimpleDateFormat("dd MMM", new Locale("id", "ID"));

    public ThreadAdapter(JSONArray initialItems, OnThreadClickListener listener) {
        this.listener = listener;
        if (initialItems != null) {
            for (int i = 0; i < initialItems.length(); i++) {
                JSONObject obj = initialItems.optJSONObject(i);
                if (obj != null) items.add(obj);
            }
        }
    }

    public void submitList(JSONArray newArray) {
        List<JSONObject> nextList = new ArrayList<>();
        if (newArray != null) {
            for (int i = 0; i < newArray.length(); i++) {
                JSONObject obj = newArray.optJSONObject(i);
                if (obj != null) nextList.add(obj);
            }
        }

        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return items.size();
            }

            @Override
            public int getNewListSize() {
                return nextList.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPos, int newPos) {
                return items.get(oldPos).optString("id", "")
                        .equals(nextList.get(newPos).optString("id", ""));
            }

            @Override
            public boolean areContentsTheSame(int oldPos, int newPos) {
                JSONObject a = items.get(oldPos);
                JSONObject b = nextList.get(newPos);
                return a.optString("buyer", "").equals(b.optString("buyer", ""))
                        && a.optString("channel", "").equals(b.optString("channel", ""))
                        && a.optString("last_message", "").equals(b.optString("last_message", ""))
                        && a.optLong("last_at", 0L) == b.optLong("last_at", 0L)
                        && a.optBoolean("paused", false) == b.optBoolean("paused", false)
                        && a.optInt("open_alerts", 0) == b.optInt("open_alerts", 0);
            }
        });

        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_thread, parent, false);
        UiMotion.attachPressScale(v);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        JSONObject obj = items.get(position);
        String threadId = obj.optString("id", "");
        String buyer = obj.optString("buyer", "Pembeli");
        String channel = obj.optString("channel", "whatsapp");
        String preview = obj.optString("last_message", "Percakapan aktif");
        long lastAt = obj.optLong("last_at", 0L);
        boolean paused = obj.optBoolean("paused", false);
        int openAlerts = obj.optInt("open_alerts", 0);

        Context ctx = holder.itemView.getContext();
        boolean isWhatsApp = "whatsapp".equalsIgnoreCase(channel);

        holder.tvAvatar.setText(extractInitial(buyer));
        holder.tvAvatar.setBackground(ContextCompat.getDrawable(
                ctx, isWhatsApp ? R.drawable.bg_circle_wa : R.drawable.bg_circle_shopee));
        holder.tvAvatar.setTextColor(ContextCompat.getColor(
                ctx, isWhatsApp ? R.color.channel_wa : R.color.channel_shopee));

        holder.tvBuyer.setText(buyer);
        holder.tvTime.setText(formatTimestamp(lastAt));
        holder.tvPreview.setText(preview);

        holder.tvChannel.setText(isWhatsApp ? "WA Business" : "Shopee Seller");
        holder.tvChannel.setBackground(ContextCompat.getDrawable(
                ctx, isWhatsApp ? R.drawable.bg_pill_wa : R.drawable.bg_pill_shopee));
        holder.tvChannel.setTextColor(ContextCompat.getColor(
                ctx, isWhatsApp ? R.color.channel_wa : R.color.channel_shopee));

        if (openAlerts > 0) {
            holder.tvFlag.setVisibility(View.VISIBLE);
            holder.tvFlag.setText("Perlu Ditinjau");
            holder.tvFlag.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_error));
            holder.tvFlag.setTextColor(ContextCompat.getColor(ctx, R.color.status_error));
        } else if (paused) {
            holder.tvFlag.setVisibility(View.VISIBLE);
            holder.tvFlag.setText("AI Dijeda");
            holder.tvFlag.setBackground(ContextCompat.getDrawable(ctx, R.drawable.bg_pill_waiting));
            holder.tvFlag.setTextColor(ContextCompat.getColor(ctx, R.color.status_waiting));
        } else {
            holder.tvFlag.setVisibility(View.GONE);
        }

        holder.itemView.setContentDescription((isWhatsApp ? "WA Business: " : "Shopee Seller: ") + buyer);
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onThreadClick(threadId, buyer, channel);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private String extractInitial(String buyer) {
        if (buyer == null) return "P";
        String clean = buyer.replaceAll("^[@+0-9\\s]+", "").trim();
        if (clean.isEmpty()) {
            clean = buyer.trim();
        }
        return clean.isEmpty() ? "P" : clean.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    private String formatTimestamp(long ts) {
        if (ts <= 0L) return "";
        Calendar now = Calendar.getInstance();
        Calendar msg = Calendar.getInstance();
        msg.setTimeInMillis(ts);
        boolean sameDay = now.get(Calendar.YEAR) == msg.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == msg.get(Calendar.DAY_OF_YEAR);
        return sameDay ? timeTodayFormat.format(new Date(ts)) : dateOlderFormat.format(new Date(ts));
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView tvAvatar;
        final TextView tvBuyer;
        final TextView tvTime;
        final TextView tvPreview;
        final TextView tvChannel;
        final TextView tvFlag;

        ViewHolder(View itemView) {
            super(itemView);
            tvAvatar = itemView.findViewById(R.id.tv_thread_avatar);
            tvBuyer = itemView.findViewById(R.id.tv_thread_buyer);
            tvTime = itemView.findViewById(R.id.tv_thread_time);
            tvPreview = itemView.findViewById(R.id.tv_thread_preview);
            tvChannel = itemView.findViewById(R.id.tv_thread_channel);
            tvFlag = itemView.findViewById(R.id.tv_thread_flag);
        }
    }
}

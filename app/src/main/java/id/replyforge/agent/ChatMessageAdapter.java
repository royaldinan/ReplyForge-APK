package id.replyforge.agent;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class ChatMessageAdapter extends RecyclerView.Adapter<ChatMessageAdapter.ViewHolder> {

    private final List<JSONObject> messages = new ArrayList<>();
    private final String defaultChannel;
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH.mm", Locale.ROOT);

    public ChatMessageAdapter(JSONArray initialMessages, String defaultChannel) {
        this.defaultChannel = defaultChannel != null ? defaultChannel : "whatsapp";
        if (initialMessages != null) {
            for (int i = 0; i < initialMessages.length(); i++) {
                JSONObject obj = initialMessages.optJSONObject(i);
                if (obj != null) messages.add(obj);
            }
        }
    }

    public boolean submitList(JSONArray newArray) {
        List<JSONObject> nextList = new ArrayList<>();
        if (newArray != null) {
            for (int i = 0; i < newArray.length(); i++) {
                JSONObject obj = newArray.optJSONObject(i);
                if (obj != null) nextList.add(obj);
            }
        }

        int oldSize = messages.size();
        int oldLastId = oldSize > 0 ? messages.get(oldSize - 1).optInt("id", -1) : -1;
        int newLastId = !nextList.isEmpty() ? nextList.get(nextList.size() - 1).optInt("id", -1) : -1;
        boolean hasNewAtEnd = nextList.size() > oldSize || (newLastId != -1 && newLastId != oldLastId);

        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override
            public int getOldListSize() {
                return messages.size();
            }

            @Override
            public int getNewListSize() {
                return nextList.size();
            }

            @Override
            public boolean areItemsTheSame(int oldPos, int newPos) {
                int idA = messages.get(oldPos).optInt("id", -1);
                int idB = nextList.get(newPos).optInt("id", -1);
                if (idA > 0 && idB > 0) return idA == idB;
                return messages.get(oldPos).optLong("created_at", 0L) == nextList.get(newPos).optLong("created_at", 0L)
                        && messages.get(oldPos).optString("text", "").equals(nextList.get(newPos).optString("text", ""));
            }

            @Override
            public boolean areContentsTheSame(int oldPos, int newPos) {
                JSONObject a = messages.get(oldPos);
                JSONObject b = nextList.get(newPos);
                return a.optString("direction", "").equals(b.optString("direction", ""))
                        && a.optString("text", "").equals(b.optString("text", ""))
                        && a.optLong("created_at", 0L) == b.optLong("created_at", 0L);
            }
        });

        messages.clear();
        messages.addAll(nextList);
        diff.dispatchUpdatesTo(this);
        return hasNewAtEnd;
    }

    public String getLatestDraftText() {
        for (int i = messages.size() - 1; i >= 0; i--) {
            JSONObject obj = messages.get(i);
            if ("out".equalsIgnoreCase(obj.optString("direction", ""))) {
                String text = obj.optString("text", "").trim();
                if (!text.isEmpty() && !text.startsWith("Catatan sistem:")) {
                    return text;
                }
            }
        }
        return "";
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat_message, parent, false);
        return new ViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        JSONObject obj = messages.get(position);
        Context ctx = holder.itemView.getContext();
        String direction = obj.optString("direction", "in");
        String text = obj.optString("text", "");
        long createdAt = obj.optLong("created_at", System.currentTimeMillis());
        String timeStr = timeFormat.format(new Date(createdAt));

        String msgChannel = obj.optString("channel", defaultChannel);
        if (msgChannel.isEmpty()) msgChannel = defaultChannel;
        boolean isWhatsApp = "whatsapp".equalsIgnoreCase(msgChannel);

        if ("in".equalsIgnoreCase(direction)) {
            holder.llBuyer.setVisibility(View.VISIBLE);
            holder.llMine.setVisibility(View.GONE);
            holder.llBuyer.setBackground(ContextCompat.getDrawable(
                    ctx, isWhatsApp ? R.drawable.bg_chat_buyer_wa : R.drawable.bg_chat_buyer_shopee));
            holder.tvBuyerText.setText(text);
            holder.tvBuyerTime.setText(timeStr);
        } else {
            holder.llBuyer.setVisibility(View.GONE);
            holder.llMine.setVisibility(View.VISIBLE);
            holder.tvMineText.setText(text);
            String suffix;
            if (text.startsWith("Catatan sistem:")) {
                suffix = " · Catatan sistem";
            } else if (isWhatsApp) {
                suffix = " · Auto-Reply";
            } else {
                suffix = " · Draf Copilot (belum terkirim)";
            }
            holder.tvMineTime.setText(timeStr + suffix);
        }
    }

    @Override
    public int getItemCount() {
        return messages.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final LinearLayout llBuyer;
        final LinearLayout llMine;
        final TextView tvBuyerText;
        final TextView tvBuyerTime;
        final TextView tvMineText;
        final TextView tvMineTime;

        ViewHolder(View itemView) {
            super(itemView);
            llBuyer = itemView.findViewById(R.id.ll_msg_buyer);
            llMine = itemView.findViewById(R.id.ll_msg_mine);
            tvBuyerText = itemView.findViewById(R.id.tv_msg_buyer_text);
            tvBuyerTime = itemView.findViewById(R.id.tv_msg_buyer_time);
            tvMineText = itemView.findViewById(R.id.tv_msg_mine_text);
            tvMineTime = itemView.findViewById(R.id.tv_msg_mine_time);
        }
    }
}

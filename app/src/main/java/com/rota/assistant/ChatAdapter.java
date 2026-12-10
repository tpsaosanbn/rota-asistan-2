package com.rota.assistant;

import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

public final class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.Holder> {
    private final List<ChatStorage.Message> items;

    public ChatAdapter(List<ChatStorage.Message> items) {
        this.items = items;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat_message, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        ChatStorage.Message m = items.get(position);
        boolean isUser = "user".equals(m.role);
        h.root.setGravity(isUser ? Gravity.END : Gravity.START);
        h.bubble.setBackgroundResource(isUser ? R.drawable.bg_bubble_user : R.drawable.bg_bubble_ai);
        h.text.setText(m.content);
        h.text.setTextColor(isUser ? 0xFF062016 : 0xFFF1F5F9);
        if (!isUser && m.badge != null && !m.badge.isEmpty()) {
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(m.badge);
        } else {
            h.badge.setVisibility(View.GONE);
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final LinearLayout root;
        final LinearLayout bubble;
        final TextView badge;
        final TextView text;

        Holder(View v) {
            super(v);
            root = v.findViewById(R.id.msg_root);
            bubble = v.findViewById(R.id.msg_bubble);
            badge = v.findViewById(R.id.msg_badge);
            text = v.findViewById(R.id.msg_text);
        }
    }
}

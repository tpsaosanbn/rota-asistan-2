package com.rota.assistant;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

public final class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.Holder> {
    public interface OnSpeakClick {
        void onSpeak(String text);
    }

    private final List<ChatStorage.Message> items;
    private final OnSpeakClick speakListener;

    public ChatAdapter(List<ChatStorage.Message> items, OnSpeakClick speakListener) {
        this.items = items;
        this.speakListener = speakListener;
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

        h.card.setBackgroundResource(isUser ? R.drawable.bg_user_prompt : R.drawable.bg_ai_response_card);
        h.avatar.setText(isUser ? "S" : "✦");
        h.sender.setText(isUser ? "Sen" : "Rota AI");
        h.text.setText(m.content);

        if (!isUser && m.badge != null && !m.badge.isEmpty()) {
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(m.badge);
        } else {
            h.badge.setVisibility(View.GONE);
        }

        h.btnCopy.setVisibility(isUser ? View.GONE : View.VISIBLE);
        h.btnSpeak.setVisibility(isUser ? View.GONE : View.VISIBLE);

        h.btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) v.getContext().getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Rota AI", m.content));
                Toast.makeText(v.getContext(), "Panoya kopyalandı", Toast.LENGTH_SHORT).show();
            }
        });
        h.btnSpeak.setOnClickListener(v -> {
            if (speakListener != null) speakListener.onSpeak(m.content);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final LinearLayout card;
        final TextView avatar;
        final TextView sender;
        final TextView badge;
        final TextView text;
        final TextView btnCopy;
        final TextView btnSpeak;

        Holder(View v) {
            super(v);
            card = v.findViewById(R.id.msg_card);
            avatar = v.findViewById(R.id.msg_avatar);
            sender = v.findViewById(R.id.msg_sender);
            badge = v.findViewById(R.id.msg_badge);
            text = v.findViewById(R.id.msg_text);
            btnCopy = v.findViewById(R.id.msg_btn_copy);
            btnSpeak = v.findViewById(R.id.msg_btn_speak);
        }
    }
}

package com.rota.assistant;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.List;

public final class AppsAdapter extends RecyclerView.Adapter<AppsAdapter.Holder> {
    public interface OnAppClick {
        void onClick(AppLauncherHelper.AppEntry entry);
    }

    private final List<AppLauncherHelper.AppEntry> items;
    private final OnAppClick listener;

    public AppsAdapter(List<AppLauncherHelper.AppEntry> items, OnAppClick listener) {
        this.items = items;
        this.listener = listener;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app_entry, parent, false);
        return new Holder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        AppLauncherHelper.AppEntry e = items.get(position);
        h.name.setText(e.label);
        h.pkg.setText(e.packageName);
        h.tag.setVisibility(e.isGame ? View.VISIBLE : View.GONE);
        if (e.icon != null) {
            h.icon.setImageDrawable(e.icon);
        } else {
            h.icon.setImageResource(android.R.drawable.sym_def_app_icon);
        }
        h.itemView.setOnClickListener(v -> listener.onClick(e));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView pkg;
        final TextView tag;

        Holder(View v) {
            super(v);
            icon = v.findViewById(R.id.app_icon);
            name = v.findViewById(R.id.app_name);
            pkg = v.findViewById(R.id.app_pkg);
            tag = v.findViewById(R.id.app_tag);
        }
    }
}

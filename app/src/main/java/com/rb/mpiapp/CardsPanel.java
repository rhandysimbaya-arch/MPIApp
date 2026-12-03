package com.rb.mpiapp;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Card view: any table on the current website page shown as searchable cards. */
final class CardsPanel {

    private static final class Row {
        String title = "";
        final List<String[]> kv = new ArrayList<>();
        String hay = "";
    }

    private final Activity a;
    private final SiteBridge site;
    private final View panel;
    private final EditText search;
    private final TextView info;
    private final Adapter adapter = new Adapter();
    private Runnable onShown;

    CardsPanel(Activity a, SiteBridge site) {
        this.a = a;
        this.site = site;
        panel = a.findViewById(R.id.cardsPanel);
        search = a.findViewById(R.id.cardSearch);
        info = a.findViewById(R.id.cardInfo);
        RecyclerView list = a.findViewById(R.id.cardList);
        list.setLayoutManager(new LinearLayoutManager(a));
        list.setAdapter(adapter);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int x, int y, int z) {
            }

            public void onTextChanged(CharSequence s, int x, int y, int z) {
                adapter.filter(s.toString());
            }

            public void afterTextChanged(Editable s) {
            }
        });
        a.findViewById(R.id.btnPrev).setOnClickListener(v -> changePage(-1));
        a.findViewById(R.id.btnNext).setOnClickListener(v -> changePage(1));
    }

    void setVisible(boolean show) {
        panel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) panel.bringToFront();
    }

    /** Reads the table on the current page; calls onShown when there is something to show. */
    void open(String node, Runnable onShown) {
        this.onShown = onShown;
        site.inject();
        site.js("__mpi.grid(" + JSONObject.quote(node) + ")", o -> {
            JSONArray rows = o == null ? null : o.optJSONArray("rows");
            if (o == null || !o.optBoolean("ok") || rows == null || rows.length() == 0) {
                toast("No table found on this page");
                return;
            }
            JSONArray heads = o.optJSONArray("heads");
            int maxCells = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONArray c = rows.optJSONArray(i);
                if (c != null) maxCells = Math.max(maxCells, c.length());
            }
            if (heads == null || heads.length() == 0) {
                heads = new JSONArray();
                for (int i = 0; i < maxCells; i++) heads.put("Column " + (i + 1));
            }
            int hn = heads.length();
            List<Row> list = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONArray cells = rows.optJSONArray(i);
                if (cells == null) continue;
                int off = Math.max(0, cells.length() - hn);
                Row r = new Row();
                StringBuilder hay = new StringBuilder();
                for (int j = 0; j < hn; j++) {
                    int idx = j + off;
                    if (idx >= cells.length()) break;
                    String hd = heads.optString(j, "").trim();
                    String val = cells.optString(idx, "").trim();
                    if (hd.isEmpty() || val.isEmpty()) continue;
                    hay.append(val).append(' ');
                    if (r.title.isEmpty()) r.title = val;
                    else r.kv.add(new String[]{hd, val});
                }
                if (r.title.isEmpty()) continue;
                r.hay = hay.toString().toLowerCase(Locale.ROOT);
                list.add(r);
            }
            if (list.isEmpty()) {
                toast("This table has no readable columns");
                return;
            }
            adapter.set(list);
            String total = o.optString("total", "");
            info.setText(list.size() + " rows on this page" + (total.isEmpty() ? "" : "  •  " + total + " total"));
            if (onShown != null) onShown.run();
        });
    }

    private void changePage(int dir) {
        site.js("__mpi.page(" + dir + ")", o -> {
            if (o == null || !"ok".equals(o.optString("r"))) {
                toast(dir > 0 ? "No next page found" : "No previous page found");
                return;
            }
            site.handler().postDelayed(() -> open(LmpSettings.priceNode(a), onShown), 1500);
        });
    }

    private void toast(String s) {
        Toast.makeText(a, s, Toast.LENGTH_SHORT).show();
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.VH> {
        List<Row> all = new ArrayList<>();
        List<Row> shown = new ArrayList<>();

        void set(List<Row> r) {
            all = r;
            filter(search.getText() == null ? "" : search.getText().toString());
        }

        void filter(String q) {
            String s = q.toLowerCase(Locale.ROOT).trim();
            shown = new ArrayList<>();
            for (Row r : all) if (s.isEmpty() || r.hay.contains(s)) shown.add(r);
            notifyDataSetChanged();
        }

        class VH extends RecyclerView.ViewHolder {
            final TextView title;
            final LinearLayout body;

            VH(View v, TextView t, LinearLayout b) {
                super(v);
                title = t;
                body = b;
            }
        }

        @Override
        public VH onCreateViewHolder(ViewGroup p, int type) {
            LinearLayout c = new LinearLayout(a);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 14));
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.WHITE);
            g.setCornerRadius(Ui.dp(a, 14));
            g.setStroke(Ui.dp(a, 1), 0xFFE0E0E0);
            c.setBackground(g);
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(-1, -2);
            lp.setMargins(Ui.dp(a, 12), Ui.dp(a, 6), Ui.dp(a, 12), Ui.dp(a, 6));
            c.setLayoutParams(lp);

            TextView t = new TextView(a);
            t.setTextSize(15);
            t.setTextColor(Ui.NAVY);
            t.setTypeface(t.getTypeface(), Typeface.BOLD);
            c.addView(t);

            LinearLayout b = new LinearLayout(a);
            b.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.setMargins(0, Ui.dp(a, 8), 0, 0);
            c.addView(b, bl);
            return new VH(c, t, b);
        }

        @Override
        public void onBindViewHolder(VH vh, int pos) {
            Row r = shown.get(pos);
            vh.title.setText(r.title);
            vh.body.removeAllViews();
            for (String[] kv : r.kv) {
                LinearLayout line = new LinearLayout(a);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setPadding(0, Ui.dp(a, 3), 0, Ui.dp(a, 3));
                TextView k = new TextView(a);
                k.setText(kv[0]);
                k.setTextSize(12);
                k.setTextColor(0xFF757575);
                line.addView(k, new LinearLayout.LayoutParams(0, -2, 0.42f));
                TextView v = new TextView(a);
                v.setText(kv[1]);
                v.setTextSize(13);
                v.setTextColor(0xFF212121);
                line.addView(v, new LinearLayout.LayoutParams(0, -2, 0.58f));
                vh.body.addView(line);
            }
        }

        @Override
        public int getItemCount() {
            return shown.size();
        }
    }
}

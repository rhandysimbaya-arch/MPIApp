package com.rb.mpiapp;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Filter;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;

/** Dropdown dialog for choosing the price node (14SRL_T1L1 by default). */
final class NodePicker {

    private static final int NAVY = 0xFF0F4271;

    private NodePicker() {
    }

    static void show(Activity a, Runnable after) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 24), dp(a, 4), dp(a, 24), 0);
        TextView sub = new TextView(a);
        sub.setText("Choose the price node to show in DIPC LMPs. You can also type another node.");
        sub.setTextColor(0xFF6B7685);
        sub.setTextSize(14);
        box.addView(sub);

        TextInputLayout til = new TextInputLayout(a, null, com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint("Price node");
        til.setBoxStrokeColor(NAVY);
        til.setHintTextColor(ColorStateList.valueOf(NAVY));
        til.setEndIconMode(TextInputLayout.END_ICON_DROPDOWN_MENU);
        til.setEndIconTintList(ColorStateList.valueOf(NAVY));
        final MaterialAutoCompleteTextView in = new MaterialAutoCompleteTextView(til.getContext());
        final List<String> nodes = LmpSettings.nodeList(a);
        final String current = LmpSettings.priceNode(a);
        ArrayAdapter<String> ad = new ArrayAdapter<String>(a, android.R.layout.simple_list_item_1, nodes) {
            @Override
            public Filter getFilter() {
                // always show the whole list, not only matches of what is typed
                return new Filter() {
                    protected FilterResults performFiltering(CharSequence c) {
                        FilterResults r = new FilterResults();
                        r.values = nodes;
                        r.count = nodes.size();
                        return r;
                    }

                    protected void publishResults(CharSequence c, FilterResults r) {
                        notifyDataSetChanged();
                    }
                };
            }

            @Override
            public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                String n = getItem(pos);
                t.setText(n + (LmpSettings.DEFAULT_NODE.equals(n) ? "   (default)" : ""));
                t.setTextColor(NAVY);
                t.setTypeface(n != null && n.equals(current) ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                t.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
                return t;
            }
        };
        in.setAdapter(ad);
        in.setText(current, false);
        in.setSingleLine(true);
        in.setThreshold(0);
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        in.setFilters(new InputFilter[]{new InputFilter.AllCaps()});
        in.setDropDownBackgroundDrawable(ContextCompat.getDrawable(a, R.drawable.bg_popup));
        in.setOnItemClickListener((parent, view, pos, id) -> in.setText(nodes.get(pos), false));
        in.setOnClickListener(v -> in.showDropDown());
        til.addView(in);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(a, 14);
        box.addView(til, lp);

        AlertDialog dlg = new MaterialAlertDialogBuilder(a)
                .setTitle("Price node")
                .setIcon(tint(a, R.drawable.ic_place))
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    LmpSettings.setPriceNode(a, in.getText() == null ? "" : in.getText().toString());
                    Toast.makeText(a, "Price node: " + LmpSettings.priceNode(a), Toast.LENGTH_SHORT).show();
                    if (after != null) after.run();
                })
                .setNeutralButton("Default", (d, w) -> {
                    LmpSettings.setPriceNode(a, LmpSettings.DEFAULT_NODE);
                    Toast.makeText(a, "Price node: " + LmpSettings.DEFAULT_NODE, Toast.LENGTH_SHORT).show();
                    if (after != null) after.run();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dlg.setOnShowListener(d -> in.postDelayed(in::showDropDown, 250));
        dlg.show();
    }

    private static Drawable tint(Activity a, int res) {
        Drawable d = ContextCompat.getDrawable(a, res);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(NAVY);
        return d;
    }

    private static int dp(Activity a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}

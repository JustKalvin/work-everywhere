package dev.workeverywhere;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;

/** Inline list that leaves focus (and the Android keyboard) in the composer. */
final class CompletionPanel extends LinearLayout {
    private final ChatStyle style;
    private final ListView list;
    private final TextView message;
    private final Button retry;
    private final Rows adapter;
    private List<ChatCompletions.Option> options = Collections.emptyList();
    private final Set<String> duplicateLabels = new HashSet<>();

    CompletionPanel(Context context, ChatStyle style, Consumer<ChatCompletions.Option> pick, Runnable reload) {
        super(context);
        this.style = style;
        setOrientation(VERTICAL);
        setBackground(style.shape(style.surface, 15, style.border));
        setPadding(style.dp(4),style.dp(3),style.dp(4),style.dp(3));
        message = style.text(14,style.muted);
        message.setMaxLines(3);
        message.setEllipsize(TextUtils.TruncateAt.END);
        message.setPadding(style.dp(10),style.dp(7),style.dp(10),style.dp(7));
        message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(message);
        retry = style.button("Coba lagi",false,v -> reload.run());
        addView(retry,new LayoutParams(-2,style.dp(48)));
        list = new ListView(context);
        list.setContentDescription("Saran untuk pesan");
        list.setDivider(null);
        adapter = new Rows();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, index, id) -> pick.accept(adapter.getItem(index)));
        addView(list);
        setVisibility(GONE);
    }

    void display(List<ChatCompletions.Option> matches, String hint, boolean canRetry) {
        setVisibility(VISIBLE);
        message.setVisibility(hint.isEmpty() ? GONE : VISIBLE);
        if (!TextUtils.equals(message.getText(),hint)) message.setText(hint);
        retry.setVisibility(canRetry ? VISIBLE : GONE);
        list.setVisibility(matches.isEmpty() ? GONE : VISIBLE);
        if (!options.equals(matches)) {
            options = matches;
            duplicateLabels.clear();
            Set<String> seen = new HashSet<>();
            for (ChatCompletions.Option option : matches)
                if (!seen.add(option.label)) duplicateLabels.add(option.label);
            adapter.notifyDataSetChanged();
            int maxRows = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 2 : 3;
            list.setLayoutParams(new LayoutParams(-1,style.dp(52)*Math.min(matches.size(),maxRows)));
            list.setSelection(0);
        }
    }
    private final class Rows extends BaseAdapter {
        public int getCount() { return options.size(); }
        public ChatCompletions.Option getItem(int i) { return options.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i, View recycled, ViewGroup parent) {
            LinearLayout row = (LinearLayout) recycled;
            if (row == null) {
                row = new LinearLayout(getContext());
                row.setOrientation(VERTICAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(style.dp(12),0,style.dp(8),0);
                row.setLayoutParams(new AbsListView.LayoutParams(-1,style.dp(52)));
                TextView title = style.text(15,style.ink);
                title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
                TextView detail = style.text(13,style.muted);
                title.setSingleLine(true); detail.setSingleLine(true);
                detail.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                row.addView(title); row.addView(detail);
            }
            ChatCompletions.Option option = getItem(i);
            ((TextView)row.getChildAt(0)).setText(option.label);
            ((TextView)row.getChildAt(1)).setText(duplicateLabels.contains(option.label) ? option.value : option.detail);
            return row;
        }
    }
}

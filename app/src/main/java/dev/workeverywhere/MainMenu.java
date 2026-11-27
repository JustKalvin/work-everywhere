package dev.workeverywhere;

import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.termux.view.R;
import java.util.function.Consumer;

/** Launch screen. The console owns navigation and service state. */
final class MainMenu extends LinearLayout {
    final LinearLayout agents;
    final LinearLayout continueSlot, attentionSlot;
    final View github, cleaner;
    private final ChatStyle style;
    private final boolean wide, showArt;

    MainMenu(ChatStyle style, Consumer<AgentSection> openAgent, OnClickListener openGitHub, OnClickListener openCleaner, OnClickListener pair) {
        super(style.ctx);
        this.style = style;
        Configuration config = getResources().getConfiguration();
        wide = config.screenWidthDp >= 600 && config.fontScale <= 1.35f;
        showArt = config.screenWidthDp >= 320 && config.fontScale <= 1.35f;
        setOrientation(VERTICAL);
        int gutter = dp(config.screenWidthDp >= 600 ? 32 : 20);
        setPadding(gutter, dp(16), gutter, dp(24));

        LinearLayout brand = new LinearLayout(getContext());
        brand.setGravity(Gravity.CENTER_VERTICAL);
        ImageView robot = new ImageView(getContext());
        robot.setImageResource(R.drawable.launcher_robot);
        robot.setScaleType(ImageView.ScaleType.FIT_CENTER);
        robot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        brand.addView(robot, new LayoutParams(dp(54), dp(54)));
        TextView name = style.text(19, style.ink);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setText("Work Everywhere");
        brand.addView(name);
        addView(brand);
        View rule = new View(getContext());
        rule.setBackgroundColor(style.border);
        addView(rule, new LayoutParams(-1, dp(1)));

        continueSlot = sessionSlot();
        attentionSlot = sessionSlot();
        addView(heading("Choose an agent", 36), spaced(config.screenHeightDp < 480 ? 16 : 28));
        agents = new LinearLayout(getContext());
        agents.setOrientation(wide ? HORIZONTAL : VERTICAL);
        addView(agents, spaced(14));
        for (AgentSection agent : AgentSection.values()) {
            View card = agentCard(agent, v -> openAgent.accept(agent));
            LayoutParams slot = wide ? new LayoutParams(0, -1, 1) : new LayoutParams(-1, -2);
            if (agents.getChildCount() > 0) {
                if (wide) slot.setMarginStart(dp(12));
                else slot.topMargin = dp(10);
            }
            agents.addView(card, slot);
        }

        addView(heading("Tools", 25), spaced(24));
        LinearLayout tools = new LinearLayout(getContext());
        tools.setOrientation(VERTICAL);
        tools.setBackground(style.shape(style.surface, 18, style.border));
        tools.setClipToOutline(true);
        addView(tools, spaced(10));
        github = tool("GitHub", "Account sign-in", R.drawable.ic_home_git, openGitHub);
        cleaner = tool("Cleaner", "Manage sessions and storage", R.drawable.ic_home_cleaner, openCleaner);
        tools.addView(github);
        View divider = new View(getContext());
        divider.setBackgroundColor(style.border);
        LayoutParams line = new LayoutParams(-1, dp(1));
        line.setMarginStart(dp(66));
        tools.addView(divider, line);
        tools.addView(cleaner);
        tools.addView(tool("Pair to Laptop", "Transfer sessions over Wi-Fi", android.R.drawable.ic_menu_share, pair));
    }

    private LinearLayout sessionSlot() {
        LinearLayout slot = new LinearLayout(getContext());
        slot.setVisibility(GONE);
        slot.setBackground(style.shape(style.surface, 16, style.border));
        slot.setClipToOutline(true);
        addView(slot, spaced(12));
        return slot;
    }

    void sessionActions(String recent, OnClickListener resume, String pending, OnClickListener review) {
        sessionAction(continueSlot, "Continue working", recent, R.drawable.ic_home_continue, resume);
        sessionAction(attentionSlot, "Needs attention", pending, R.drawable.ic_home_attention, review);
    }

    private void sessionAction(LinearLayout slot, String title, String summary, int glyph, OnClickListener action) {
        if (java.util.Objects.equals(slot.getTag(), summary)) return;
        slot.setTag(summary);
        slot.removeAllViews();
        slot.setVisibility(summary == null ? GONE : VISIBLE);
        if (summary != null) slot.addView(tool(title, summary, glyph, action), new LayoutParams(-1, -2));
    }

    @Override protected void onMeasure(int width, int height) {
        int bounded = Math.min(MeasureSpec.getSize(width), dp(860));
        super.onMeasure(MeasureSpec.makeMeasureSpec(bounded, MeasureSpec.EXACTLY), height);
    }

    private TextView heading(String title, int size) {
        TextView heading = style.text(size, style.ink);
        heading.setTypeface(Typeface.SERIF);
        heading.setText(title);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        return heading;
    }

    private View agentCard(AgentSection agent, OnClickListener open) {
        boolean claude = agent == AgentSection.CLAUDE;
        int fill = claude ? tone(0xFFFAD1AF, 0xFF482F23) : tone(0xFFC5DFCB, 0xFF203B30);
        int ink = claude ? tone(0xFF48281B, 0xFFFFDFC8) : tone(0xFF1D3E31, 0xFFDAF3DE);
        int art = claude ? tone(0xFFAD4D28, 0xFFEF9B6A) : tone(0xFF357053, 0xFF8FCAA4);
        LinearLayout card = destination(agent.title, open);
        card.setBackground(style.touch(fill, 20, 0));
        card.setClipToOutline(true);
        card.setMinimumHeight(dp(wide ? 146 : 118));
        card.setPaddingRelative(dp(20), dp(14), dp(12), dp(14));

        LinearLayout copy = new LinearLayout(getContext());
        copy.setOrientation(VERTICAL);
        copy.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView maker = style.text(11, ink);
        maker.setLetterSpacing(.12f);
        maker.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        maker.setText(claude ? "ANTHROPIC" : "OPENAI");
        copy.addView(maker);
        TextView label = style.text(27, ink);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setText(agent.title);
        copy.addView(label, spaced(3));
        card.addView(copy, new LayoutParams(0, -2, 1));
        if (showArt) {
            ImageView illustration = icon(claude ? R.drawable.art_home_claude : R.drawable.art_home_codex, art);
            card.addView(illustration, new LayoutParams(dp(wide ? 90 : 98), dp(82)));
        }
        return card;
    }

    private View tool(String title, String summary, int resource, OnClickListener open) {
        LinearLayout row = destination(title, open);
        row.setContentDescription(title + ". " + summary);
        row.setMinimumHeight(dp(72));
        row.setPaddingRelative(dp(14), dp(11), dp(16), dp(11));
        row.setBackground(style.touch(android.graphics.Color.TRANSPARENT, 0, 0));
        ImageView glyph = icon(resource, style.ink);
        glyph.setPadding(dp(9), dp(9), dp(9), dp(9));
        glyph.setBackground(style.shape(style.tint, 12, 0));
        row.addView(glyph, new LayoutParams(dp(40), dp(40)));
        LinearLayout copy = new LinearLayout(getContext());
        copy.setOrientation(VERTICAL);
        copy.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        TextView label = style.text(17, style.ink);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setText(title);
        copy.addView(label);
        TextView detail = style.text(14, style.muted);
        detail.setText(summary);
        copy.addView(detail);
        LayoutParams column = new LayoutParams(0, -2, 1);
        column.setMarginStart(dp(12));
        column.setMarginEnd(dp(8));
        row.addView(copy, column);
        row.addView(icon(R.drawable.ic_home_chevron, style.muted), new LayoutParams(dp(20), dp(20)));
        return row;
    }

    private LinearLayout destination(String title, OnClickListener open) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setContentDescription(title);
        row.setOnClickListener(open);
        row.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(Button.class.getName());
            }
        });
        return row;
    }

    void setToolsEnabled(boolean enabled) {
        if (github.isEnabled() == enabled) return;
        github.setEnabled(enabled);
        cleaner.setEnabled(enabled);
        github.setAlpha(enabled ? 1f : .55f);
        cleaner.setAlpha(enabled ? 1f : .55f);
    }

    private ImageView icon(int resource, int color) {
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(resource);
        icon.setColorFilter(color);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private LayoutParams spaced(int top) {
        LayoutParams params = new LayoutParams(-1, -2);
        params.topMargin = dp(top);
        return params;
    }

    private int tone(int day, int night) { return style.dark ? night : day; }
    private int dp(int value) { return style.dp(value); }
}

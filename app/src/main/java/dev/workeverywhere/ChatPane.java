package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.*;
import java.io.File;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;
import io.noties.markwon.*;

final class ChatPane extends LinearLayout {
    private final ChatStyle style;
    private final Markwon markdown;
    private final LinearLayout hero, transcript, footer, composeBox, actions;
    private final ScrollView scroll;
    private final TextView title, status;
    private final Button open, clone, approval;
    private final CompletionPanel completions;
    private final Button slash, dollar;
    private final Consumer<File> newChat;
    final EditText input;
    private final SendButton send;
    private final List<TextView> bodies = new ArrayList<>();
    private CodexChat chat;
    private CodexChat.Approval visibleApproval;

    ChatPane(Activity context, ChatStyle s, Runnable browse, Runnable cloneRepo, Consumer<File> newChat) {
        super(context);
        this.style = s;
        this.newChat = newChat;
        markdown = Markwon.builder(context).usePlugin(new AbstractMarkwonPlugin() {
            @Override public void configureConfiguration(MarkwonConfiguration.Builder builder) {
                builder.linkResolver((view, link) -> {
                    Uri uri = Uri.parse(link);
                    if ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) {
                        try { context.startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                        catch (ActivityNotFoundException ignored) { Toast.makeText(context, "Browser tidak tersedia.", Toast.LENGTH_SHORT).show(); }
                    }
                });
            }
        }).build();
        setOrientation(VERTICAL);
        setBackgroundColor(s.bg);
        setFocusableInTouchMode(true);

        hero = column();
        hero.setGravity(Gravity.CENTER);
        hero.setPadding(dp(22),0,dp(22),0);
        hero.addView(s.mark(60));
        title = s.text(32, s.ink);
        title.setTypeface(Typeface.SERIF); title.setGravity(Gravity.CENTER);
        title.setPadding(0,dp(16),0,dp(18));
        hero.addView(title);
        actions = new LinearLayout(context);
        actions.setGravity(Gravity.CENTER);
        open = s.button("Buka folder", true, v -> browse.run());
        clone = s.button("Clone repo", false, v -> cloneRepo.run());
        actions.addView(open, new LayoutParams(-2,dp(48)));
        LayoutParams second = new LayoutParams(-2,dp(48)); second.leftMargin = dp(8);
        actions.addView(clone,second);
        hero.addView(actions);
        addView(hero, new LayoutParams(-1,0,1));

        scroll = new ScrollView(context);
        scroll.setFillViewport(false);
        transcript = column(); transcript.setPadding(dp(18),dp(16),dp(18),dp(12));
        scroll.addView(transcript);
        addView(scroll, new LayoutParams(-1,0,1));

        footer = column(); footer.setPadding(dp(12),0,dp(12),dp(10));
        status = s.text(13,s.muted);
        status.setPadding(dp(9),dp(5),dp(9),dp(5));
        footer.addView(status);
        approval = s.button("Tinjau permintaan izin",false,v -> reviewApproval());
        footer.addView(approval, new LayoutParams(-1,dp(48)));
        completions = new CompletionPanel(context, s, this::chooseCompletion, this::retryCatalog);
        LayoutParams panelLayout = new LayoutParams(-1,-2);
        panelLayout.bottomMargin = dp(4);
        footer.addView(completions,panelLayout);
        composeBox = new LinearLayout(context);
        composeBox.setGravity(Gravity.BOTTOM);
        composeBox.setPadding(dp(7),dp(5),dp(5),dp(5));
        composeBox.setBackground(s.shape(s.surface,26,s.border));
        slash = shortcut("/", "Tampilkan perintah chat");
        dollar = shortcut("$", "Sisipkan skill");
        composeBox.addView(slash,new LayoutParams(dp(40),dp(48)));
        composeBox.addView(dollar,new LayoutParams(dp(40),dp(48)));
        input = new EditText(context) {
            @Override protected void onSelectionChanged(int start,int end) {
                super.onSelectionChanged(start,end);
                updateCompletions();
            }
        };
        input.setHint("Kirim pesan ke Codex…"); input.setTextSize(16);
        input.setContentDescription("Pesan untuk Codex");
        input.setTextColor(s.ink); input.setHintTextColor(s.muted);
        input.setBackgroundColor(0x00000000);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setMaxLines(5); input.setMinHeight(dp(48));
        input.setPadding(dp(9),dp(10),dp(5),dp(10));
        input.setOnEditorActionListener((view,id,event) -> {
            if (id != EditorInfo.IME_ACTION_SEND) return false;
            submit(); return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence value,int start,int count,int after) {}
            public void onTextChanged(CharSequence value,int start,int before,int count) {
                if (chat != null) chat.draft = value.toString();
                updateSend();
                updateCompletions();
            }
            public void afterTextChanged(Editable text) {}
        });
        composeBox.addView(input,new LayoutParams(0,-2,1));
        send = new SendButton(context);
        send.setOnClickListener(v -> { if (chat != null && chat.busy) chat.interrupt(); else submit(); });
        composeBox.addView(send,new LayoutParams(dp(48),dp(48)));
        footer.addView(composeBox);
        addView(footer);
    }

    private int dp(int v) { return style.dp(v); }
    private Button shortcut(String symbol, String description) {
        Button button = style.button(symbol,false,v -> {
            if (chat == null) return;
            input.requestFocus();
            int start = Math.max(0,Math.min(input.getSelectionStart(),input.getSelectionEnd()));
            int end = Math.max(start,Math.max(input.getSelectionStart(),input.getSelectionEnd()));
            boolean skill = symbol.equals("$");
            boolean leadSpace = skill && start>0 && !Character.isWhitespace(input.getText().charAt(start-1));
            boolean trailSpace = skill && end<input.length() && !Character.isWhitespace(input.getText().charAt(end));
            String prefix = (leadSpace ? " " : "")+symbol;
            replace(start,end,prefix+(trailSpace ? " " : ""));
            input.setSelection(start+prefix.length());
            getContext().getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(input,0);
        });
        button.setContentDescription(description);
        button.setTextColor(style.accent);
        button.setPadding(0,0,0,0);
        button.setBackground(style.touch(style.surface,18,0));
        return button;
    }
    private void replace(int start,int end,String value) {
        input.getText().replace(start,end,value);
        input.setSelection(start+value.length());
    }
    private ChatCompletions token() {
        if (chat == null || chat.closed || input == null || input.getSelectionStart()!=input.getSelectionEnd()) return null;
        return ChatCompletions.at(input.getText().toString(),input.getSelectionStart());
    }
    private void updateCompletions() {
        if (input == null || completions == null) return;
        slash.setEnabled(chat != null && !chat.closed && input.length()==0);
        dollar.setEnabled(chat != null && !chat.closed);
        ChatCompletions token = token();
        if (token == null) { completions.setVisibility(GONE); return; }
        List<ChatCompletions.Option> items = ChatCompletions.COMMANDS;
        String empty = "Tidak ada perintah chat yang cocok.";
        ChatCompletions.Catalog catalog = null;
        if (token.kind == ChatCompletions.Kind.SKILL) {
            chat.loadSkills();
            catalog = chat.skills;
            empty = token.query.equals("$") ? "Belum ada skill aktif di folder ini." : "Tidak ada skill yang cocok.";
        } else if (token.kind == ChatCompletions.Kind.MODEL) {
            chat.loadModels();
            catalog = chat.models;
            empty = "Tidak ada model yang cocok.";
        }
        if (catalog != null) {
            if (!catalog.error.isEmpty()) {
                completions.display(Collections.emptyList(),catalog.error,true);
                return;
            }
            if (!catalog.loaded) {
                completions.display(Collections.emptyList(),token.kind == ChatCompletions.Kind.SKILL ? "Memuat skill…" : "Memuat model…",false);
                return;
            }
            items = catalog.options;
        }
        List<ChatCompletions.Option> matches = token.filter(items);
        completions.display(matches,matches.isEmpty() ? empty : "",false);
    }
    private void retryCatalog() {
        ChatCompletions token = token();
        if (token == null) return;
        if (token.kind == ChatCompletions.Kind.SKILL) chat.skills.reset();
        if (token.kind == ChatCompletions.Kind.MODEL) chat.models.reset();
        updateCompletions();
    }
    private void chooseCompletion(ChatCompletions.Option option) {
        ChatCompletions token = token();
        if (token == null) return;
        if (token.kind == ChatCompletions.Kind.MODEL) {
            if (chat.pickModel(option.value)) input.setText("");
            else if (chat.busy) Toast.makeText(getContext(),"Tunggu hingga respons selesai untuk mengganti model.",Toast.LENGTH_SHORT).show();
            return;
        }
        if (token.kind == ChatCompletions.Kind.SKILL) chat.pickSkill(option);
        int end = token.end;
        boolean followedBySpace = end < input.length() && input.getText().charAt(end)==' ';
        String separator = end == input.length() || followedBySpace ? " " : "";
        replace(token.start,end+(followedBySpace ? 1 : 0),option.label+separator);
        input.requestFocus();
    }
    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(VERTICAL);
        return layout;
    }
    private void submit() {
        if (chat == null || chat.closed || chat.busy || chat.threadId == null) return;
        String text = input.getText().toString();
        String command = text.trim().toLowerCase(Locale.ROOT);
        if (command.equals("/") || command.equals("$")) { replace(0,input.length(),command); return; }
        if (command.equals("/skills") || command.equals("/model")) {
            replace(0,input.length(),command.equals("/skills") ? "$" : "/model ");
            return;
        }
        if (command.startsWith("/model ")) {
            if (chat.pickModel(text.trim().substring(7).trim())) input.setText("");
            else Toast.makeText(getContext(),"Pilih model dari daftar.",Toast.LENGTH_SHORT).show();
            return;
        }
        if (command.equals("/new")) {
            input.setText("");
            newChat.accept(chat.folder);
            return;
        }
        if (command.matches("/[a-z][a-z-]*") && ChatCompletions.COMMANDS.stream().noneMatch(o -> o.label.equals(command))) {
            Toast.makeText(getContext(),"Perintah ini belum tersedia di chat. Buka /help atau Terminal Codex.",Toast.LENGTH_LONG).show();
            return;
        }
        if (chat.submit(text)) {
            input.setText("");
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }
    private void updateSend() {
        if (send == null) return;
        boolean stop = chat != null && chat.busy;
        send.stop = stop;
        boolean enabled = chat != null && !chat.closed &&
            (stop ? chat.turnId != null && !chat.interrupting : chat.threadId != null && !chat.draft.trim().isEmpty());
        send.setEnabled(enabled);
        send.setAlpha(enabled ? 1f : .45f);
        send.setContentDescription(stop ? "Hentikan respons" : "Kirim pesan");
        send.invalidate();
    }
    void show(CodexChat next, boolean ready, String serviceStatus) {
        boolean switched = chat != next;
        if (switched) {
            chat = next;
            transcript.removeAllViews(); bodies.clear();
            input.setText(chat == null ? "" : chat.draft);
            input.setSelection(input.length());
        }
        boolean home = chat == null;
        boolean empty = home || chat.messages.isEmpty();
        hero.setVisibility(empty ? VISIBLE : GONE); scroll.setVisibility(empty ? GONE : VISIBLE);
        title.setText(home ? "Mulai dari folder kerja" : "Apa yang ingin\nkamu kerjakan?");
        actions.setVisibility(home ? VISIBLE : GONE);
        open.setEnabled(ready); clone.setEnabled(ready);
        composeBox.setVisibility(home ? GONE : VISIBLE);
        input.setEnabled(!home && !chat.closed);
        String note = serviceStatus;
        visibleApproval = home || chat.approvals.isEmpty() ? null : chat.approvals.values().iterator().next();
        if (note == null) {
            if (!home && chat.threadId == null && !chat.closed) note = "Menghubungkan ke Codex…";
            else if (!home && chat.interrupting) note = "Menghentikan respons…";
            else if (!home && visibleApproval == null) note = chat.activity;
            else if (home && !ready) note = "Menyiapkan ruang kerja…";
        }
        status.setText(note);
        status.setVisibility(note == null || note.isEmpty() ? GONE : VISIBLE);
        approval.setVisibility(visibleApproval == null ? GONE : VISIBLE);
        if (visibleApproval != null)
            approval.setText(visibleApproval.questions == null ? "Tinjau permintaan izin" : "Jawab pertanyaan Codex");
        footer.setVisibility(home && status.getVisibility() == GONE ? GONE : VISIBLE);
        if (!home) renderMessages(switched);
        updateSend();
        updateCompletions();
    }
    private void renderMessages(boolean switched) {
        boolean follow = switched || !scroll.canScrollVertically(1);
        int existing = bodies.size();
        for (int i=0; i<chat.messages.size(); i++) {
            CodexChat.Message message = chat.messages.get(i);
            if (i>=existing) addMessage(message);
            TextView body = bodies.get(i);
            // Completed bubbles are immutable; streaming bubbles get plain deltas until Markdown is final.
            if (body.getTag() == message) continue;
            if (message.complete) {
                if (message.user) body.setText(message.text); else markdown.setMarkdown(body,message.text);
                body.setTag(message);
            } else if (!TextUtils.equals(body.getText(),message.text)) body.setText(message.text);
        }
        if (follow) scroll.post(() -> scroll.scrollTo(0,transcript.getHeight()));
    }
    private void addMessage(CodexChat.Message message) {
        if (!message.user) {
            LinearLayout byline = new LinearLayout(getContext());
            byline.setGravity(Gravity.CENTER_VERTICAL);
            byline.addView(style.mark(24));
            TextView author = style.text(13,style.muted);
            author.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            author.setText("Codex"); author.setPadding(dp(7),0,0,0);
            byline.addView(author); transcript.addView(byline);
        }
        TextView body = style.text(16,style.ink);
        body.setTextIsSelectable(true);
        body.setLineSpacing(dp(3),1);
        LayoutParams p = new LayoutParams(message.user ? -2 : -1,-2);
        p.bottomMargin=dp(20);
        if (message.user) {
            p.gravity=Gravity.END; p.leftMargin=dp(36);
            body.setPadding(dp(14),dp(10),dp(14),dp(10));
            body.setBackground(style.shape(style.tint,18,0));
        } else { p.topMargin=dp(6); }
        transcript.addView(body,p); bodies.add(body);
    }
    private void reviewApproval() {
        CodexChat owner = chat;
        CodexChat.Approval pending = visibleApproval;
        if (owner == null || pending == null) return;
        if (pending.questions != null && pending.canAllow) {
            showQuestions(owner,pending);
            return;
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(getContext()).setTitle("Izinkan tindakan ini?")
            .setMessage(pending.detail.isEmpty() ? "Codex tidak mengirim detail tindakan." : pending.detail)
            .setNegativeButton("Tolak", (d,i) -> owner.decide(pending,false));
        if (pending.canAllow) dialog.setPositiveButton("Izinkan sekali",(d,i) -> owner.decide(pending,true));
        dialog.show();
    }
    private void showQuestions(CodexChat owner, CodexChat.Approval prompt) {
        ScrollView scroller = new ScrollView(getContext());
        LinearLayout fields = column();
        fields.setPadding(dp(20),dp(8),dp(20),dp(8));
        scroller.addView(fields);
        Map<String,java.util.function.Supplier<String>> values = new LinkedHashMap<>();
        for (int i=0;i<prompt.questions.length();i++) {
            JSONObject q=prompt.questions.optJSONObject(i);
            if (q==null) continue;
            String id=q.optString("id");
            TextView label=style.text(16,style.ink);
            label.setText(q.optString("question")); fields.addView(label);
            RadioGroup options=new RadioGroup(getContext());
            JSONArray choices=q.optJSONArray("options");
            for (int j=0;choices!=null && j<choices.length();j++) {
                JSONObject option=choices.optJSONObject(j);
                if (option==null) continue;
                RadioButton radio=new RadioButton(getContext());
                radio.setTag(option.optString("label"));
                String description=option.optString("description");
                radio.setText(option.optString("label")+(description.isEmpty()?"":"\n"+description));
                options.addView(radio);
            }
            fields.addView(options);
            EditText other=new EditText(getContext());
            if (options.getChildCount()==0 || q.optBoolean("isOther")) {
                other.setHint("Jawabanmu");
                if (q.optBoolean("isSecret")) other.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                fields.addView(other);
            }
            values.put(id,() -> {
                String custom=other.getText().toString().trim();
                if (!custom.isEmpty()) return custom;
                RadioButton checked=options.findViewById(options.getCheckedRadioButtonId());
                return checked==null?"":(String)checked.getTag();
            });
        }
        AlertDialog dialog=new AlertDialog.Builder(getContext()).setTitle("Pertanyaan Codex").setView(scroller)
            .setNegativeButton("Nanti",null).setPositiveButton("Kirim",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            JSONObject answers=new JSONObject();
            for (Map.Entry<String,java.util.function.Supplier<String>> field:values.entrySet()) {
                String value=field.getValue().get();
                if (value.isEmpty()) {
                    Toast.makeText(getContext(),"Isi setiap jawaban terlebih dahulu.",Toast.LENGTH_SHORT).show();
                    return;
                }
                try { answers.put(field.getKey(),CodexChat.obj("answers",new JSONArray().put(value))); }
                catch (org.json.JSONException e) { throw new IllegalStateException(e); }
            }
            owner.answer(prompt,answers); dialog.dismiss();
        });
    }
    private final class SendButton extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean stop;
        SendButton(Context context) {
            super(context); setFocusable(true); setBackground(style.touch(style.accent,24,0));
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float x=getWidth()/2f, y=getHeight()/2f;
            paint.setColor(style.onAccent);
            if (stop) {
                paint.setStyle(Paint.Style.FILL);
                c.drawRoundRect(x-dp(6),y-dp(6),x+dp(6),y+dp(6),dp(2),dp(2),paint);
            } else {
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeWidth(dp(2));
                c.drawLine(x,y+dp(8),x,y-dp(8),paint);
                c.drawLine(x,y-dp(8),x-dp(7),y-dp(1),paint);
                c.drawLine(x,y-dp(8),x+dp(7),y-dp(1),paint);
            }
        }
    }
}

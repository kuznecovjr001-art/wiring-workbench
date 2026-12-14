package org.wiringworkbench.android;

import android.content.ContentValues;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Editable;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ReplacementSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.wiringworkbench.android.Db.s;
import static org.wiringworkbench.android.FitterActivity.*;

final class WiresScreen {
    static String designation(ContentValues w) { return s(w, "core").isEmpty() ? s(w, "cable") : s(w, "core"); }
    static String endText(ContentValues w, boolean a) {
        String p = s(w, a ? "from_point" : "to_point"), pin = s(w, a ? "from_pin" : "to_pin");
        String n = Wiring.normPos(p);
        String contact=(n.isEmpty() ? "—" : n) + (pin.isEmpty() ? "" : " : " + pin);
        return FieldRecords.withPlace(w,a,contact);
    }

    static void connectionRow(MainActivity a, LinearLayout parent, ContentValues wire, int ends,
                              ConnectionProgress state, Consumer<String> mark) {
        LinearLayout card = a.col();
        card.setMinimumHeight(a.dp(52));
        card.setPadding(a.dp(4), a.dp(3), a.dp(4), a.dp(3));
        card.setBackground(a.press(a.outlined(CARD, Theme.LINE, 10), 10));
        LinearLayout.LayoutParams rowParams = a.lp();
        rowParams.bottomMargin = a.dp(4);
        parent.addView(card, rowParams);
        LinearLayout row = a.row();
        card.addView(row, a.lp());

        boolean localFrom = (ends & 1) != 0;
        boolean singleEnd = ends == 1 || ends == 2;
        String from = address(wire, true), to = address(wire, false);
        if (ends != 0) {
            String pin = s(wire, localFrom ? "from_pin" : "to_pin");
            TextView contact = a.mono(pin.isEmpty() ? "—" : pin, 16, INK);
            contact.setGravity(Gravity.CENTER);
            row.addView(contact, new LinearLayout.LayoutParams(a.dp(a.tablet() ? 48 : 36), -2));
        }
        LinearLayout info = a.col();
        info.addView(a.mono(designation(wire), 14, INK));
        String route = ends == 0 ? from + " → " + to : ends == 3 ? "↔ " + to : "→ " + (localFrom ? to : from);
        if (EndpointIndex.unassigned(wire)) {
            String source=FieldRecords.sourceLabel(wire);
            if (!source.isEmpty()) info.addView(a.text(source,13,SUB,true));
            if (from.equals("— unlisted") && from.equals(to)) route="No end addresses in the table";
        }
        info.addView(a.text(route, 14, INK, true));
        String kind = s(wire, "kind");
        if (ConnectionTable.unknown(wire)) {
            info.addView(a.text("Check the operation type against the source — "+kind,14,WARN,true));
            info.addView(a.text("Previous marks · A "+(Db.b(wire,"done_a")?"✓":"—")+
                    " · B "+(Db.b(wire,"done_b")?"✓":"—")+" · Sleeve "+(Db.b(wire,"sleeve_done")?"✓":"—")+(Db.b(wire,"sleeve_b_done")?" · End B ✓":""),13,SUB,false));
        }
        if (Wiring.SCREEN.equals(kind)) info.addView(a.badge("Shield", ACCENT, ACCENT_BG));
        if (Wiring.RESERVE.equals(kind)) info.addView(a.badge("Spare conductor", WARN, WARN_BG));
        if (Wiring.OPEN.equals(kind)) info.addView(a.badge("Unterminated end", WARN, WARN_BG));
        if (Wiring.isPe(kind, s(wire, "core"), s(wire, "cable"))) info.addView(a.badge("PE", OK, OK_BG));
        TextView attention = a.badge(a.onlyNotes?"Note · "+s(wire,"field_note"):"Has a note", WARN, WARN_BG);
        if (a.onlyNotes) attention.setTextSize(14);
        attention.setVisibility(s(wire, "field_note").isEmpty() ? View.GONE : View.VISIBLE);
        info.addView(attention);

        ContactDetails details = new ContactDetails(a);
        card.addView(details, a.lp());
        long id = Db.id(wire);
        Runnable displayDetails = () -> {
            boolean expanded = a.expandedConnections.contains(id);
            if (expanded && details.fields.getChildCount() == 0) addParameters(a, details, wire, ends);
            details.setVisibility(expanded ? View.VISIBLE : View.GONE);
            androidx.core.view.ViewCompat.setStateDescription(card, expanded ? "Details expanded" : "Details collapsed");
        };
        Runnable toggleDetails = () -> {
            if (!a.expandedConnections.remove(id)) a.expandedConnections.add(id);
            displayDetails.run();
        };
        card.setOnClickListener(v -> toggleDetails.run());
        details.fields.setOnClickListener(v -> toggleDetails.run());
        displayDetails.run();
        Runnable refreshRecords = () -> {
            attention.setVisibility(s(wire, "field_note").isEmpty() ? View.GONE : View.VISIBLE);
            details.resetFields();
            displayDetails.run();
        };
        LinearLayout.LayoutParams infoParams = a.weight();
        infoParams.leftMargin = a.dp(4);
        infoParams.rightMargin = a.dp(6);
        row.addView(info, infoParams);

        boolean stacked=a.textWidth()<430;
        LinearLayout actionsRow=stacked ? a.row() : row;
        if (stacked) {
            LinearLayout.LayoutParams controls=a.lp();
            controls.topMargin=a.dp(4);
            card.addView(actionsRow,1,controls);
        }
        LinearLayout marks = a.col();
        if (state.needA && (ends == 0 || localFrom))
            addEndMark(a, marks, singleEnd ? "Connect" : "From", "From", from, state.doneA, () -> mark.accept("done_a"));
        if (state.needB && (ends == 0 || (ends & 2) != 0))
            addEndMark(a, marks, singleEnd ? "Connect" : "To", "To", to, state.doneB, () -> mark.accept("done_b"));
        if (state.needSleeve) {
            String operation=Wiring.OPEN.equals(kind)?"Insulation":"Sleeve";
            String label=state.needSleeve2 ? operation+" · origin"
                    : Wiring.SCREEN.equals(kind) ? "Shield end finished" : Wiring.sleeveLabel(kind);
            addMarkButton(a,marks,a.toggle(label,state.sleeve,()->mark.accept("sleeve_done")));
            if (state.needSleeve2)
                addMarkButton(a,marks,a.toggle(operation+" · destination",state.sleeve2,()->mark.accept("sleeve_b_done")));
        }
        if (stacked) actionsRow.addView(marks,a.weight());
        else if (marks.getChildCount()!=0) actionsRow.addView(marks,new LinearLayout.LayoutParams(
                a.dp(Math.round(148*Math.max(1f,a.getResources().getConfiguration().fontScale))),-2));

        Runnable actions = () -> {
            List<String> names = new ArrayList<>();
            List<Runnable> choices = new ArrayList<>();
            names.add(details.getVisibility() == View.VISIBLE ? "Hide details" : "Show details");
            choices.add(toggleDetails);
            names.add("Measurement and note");
            choices.add(() -> FieldRecords.editWire(a,wire,()->{
                a.wireRecordSaved();
                if (a.onlyNotes || !a.wireSearch.trim().isEmpty()) a.render();
                else refreshRecords.run();
            }));
            if (singleEnd && (localFrom ? state.needB : state.needA)) {
                boolean done = localFrom ? state.doneB : state.doneA;
                names.add((done ? "Clear the opposite end · " : "Connect the opposite end · ") + (localFrom ? to : from));
                choices.add(() -> mark.accept(localFrom ? "done_b" : "done_a"));
            }
            String source = s(wire, "source_ref");
            if (!source.isEmpty()) {
                names.add(source.contains("\nКомментарий Excel ") || source.contains("\nSpreadsheet comment ") ? "Source row · original note" : "Source row");
                choices.add(() -> a.alert("Source row", source));
            }
            a.choose(designation(wire), names, choices);
        };
        card.setOnLongClickListener(v -> { actions.run(); return true; });
        Button menu = a.button("⋮", actions, false);
        menu.setPadding(0, 0, 0, 0);
        menu.setContentDescription("Connection actions " + designation(wire));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(a.dp(48), a.dp(48));
        mp.leftMargin = a.dp(2);
        actionsRow.addView(menu, mp);
    }

    private static void addEndMark(MainActivity a, LinearLayout marks, String caption, String side,
                                   String address, boolean done, Runnable onClick) {
        Button button = a.toggle(done ? (caption.equals("Connect") ? "Connected" : caption) : caption,
                done, onClick, R.drawable.ic_plug, R.drawable.ic_plug_on);
        button.setContentDescription(side + " " + address + (done ? ": connected" : ": unconnected"));
        addMarkButton(a, marks, button);
    }

    private static void addMarkButton(MainActivity a, LinearLayout marks, Button button) {
        button.setTextSize(14);
        button.setPadding(a.dp(6),a.dp(5),a.dp(6),a.dp(5));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,-2);
        if (marks.getChildCount() != 0) p.topMargin = a.dp(4);
        marks.addView(button, p);
    }

    private static String address(ContentValues wire, boolean from) {
        String raw = s(wire, from ? "from_point" : "to_point").trim();
        if (Wiring.isRealPoint(raw)) return endText(wire, from);
        return FieldRecords.withPlace(wire,from,FieldRecords.freeEnd(wire,from));
    }

    private static void addParameters(MainActivity a, ContactDetails details, ContentValues wire, int ends) {
        if (ends!=0 && (!s(wire,"from_place").isEmpty() || !s(wire,"to_place").isEmpty())) {
            details.addField(a.text("From: "+address(wire,true),13,INK,true));
            details.addField(a.text("To: "+address(wire,false),13,INK,true));
        }
        if (ends == 3) {
            details.addField(a.text("Termination: " + dash(s(wire, "from_pin")) + " · " + dash(s(wire, "termin_a")), 13, INK, true));
            details.addField(a.text("Termination: " + dash(s(wire, "to_pin")) + " · " + dash(s(wire, "termin_b")), 13, INK, true));
        } else if (ends != 0) {
            String termination = s(wire, (ends & 1) != 0 ? "termin_a" : "termin_b");
            details.addField(a.text("Termination: " + dash(termination), 13, INK, true));
        }
        details.addField(a.text("Wire type: " + dash(s(wire, "cable_mark")), 13, INK, false));
        details.addField(a.text("Cross-section: " + withUnit(s(wire, "section"), "mm²"), 13, INK, false));
        String measure=s(wire,"measured_m");
        details.addField(a.text((measure.isEmpty()?"Length: ":"Table length: ") + length(wire), 13, INK, false));
        if (!measure.isEmpty()) details.addField(a.text("Measured length: " + withUnit(measure,"m"),13,INK,true));
        details.addField(a.text("Harness: " + dash(s(wire, "harness")), 13, INK, false));
        String note=s(wire,"field_note");
        if (!a.onlyNotes && !note.isEmpty()) details.addField(a.text("Note: " + note, 13, INK, false));
    }

    private static final class ContactDetails extends HorizontalScrollView {
        private static final Pattern WORD = Pattern.compile("\\S+");
        final LinearLayout fields;
        private int longestWord;

        ContactDetails(MainActivity a) {
            super(a);
            setFocusable(false);
            setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(2));
            fields = a.col();
            addView(fields, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        }

        void addField(TextView view) {
            SpannableString text = new SpannableString(view.getText());
            Matcher words = WORD.matcher(text);
            while (words.find()) {
                int width = WholeWord.width(view.getPaint(), text, words.start(), words.end());
                longestWord = Math.max(longestWord, width);
                text.setSpan(new WholeWord(), words.start(), words.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            view.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);
            view.setText(text);
            fields.addView(view, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }

        void resetFields() {
            longestWord=0;
            fields.removeAllViews();
        }

        @Override protected void measureChildWithMargins(View child, int widthSpec, int widthUsed, int heightSpec, int heightUsed) {
            int available = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight() - widthUsed;
            int width = MeasureSpec.makeMeasureSpec(Math.max(available, longestWord), MeasureSpec.EXACTLY);
            int height = getChildMeasureSpec(heightSpec, getPaddingTop() + getPaddingBottom() + heightUsed, LayoutParams.WRAP_CONTENT);
            child.measure(width, height);
        }
    }

    private static final class WholeWord extends ReplacementSpan {
        static int width(Paint paint, CharSequence text, int start, int end) {
            return (int)Math.ceil(paint.measureText(text, start, end));
        }

        @Override public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) paint.getFontMetricsInt(fm);
            return width(paint, text, start, end);
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            canvas.drawText(text, start, end, x, y, paint);
        }
    }

    private static String dash(String value) { return value.isEmpty() ? "—" : value; }
    static boolean hasLengthUnit(ContentValues wire) {
        return !s(wire,"source_ref").contains("\nThe source table does not specify the length unit.");
    }

    static String length(ContentValues wire) {
        String raw=s(wire,"length").trim();
        if (!raw.isEmpty() && !raw.matches("[0-9]+(?:[.,][0-9]+)?")) return raw+" · review";
        if(!s(wire,"previous_length").isEmpty())return withUnit(raw,"m")+" · reference revision";
        return !raw.isEmpty() && !hasLengthUnit(wire) ? raw+" (unit unspecified)" : withUnit(raw,"m");
    }


    private static String withUnit(String raw, String unit) {
        String value = raw.trim();
        return value.matches("[0-9.,]+") ? value.replace('.', ',') + " " + unit : dash(value);
    }
    /** Search text of a row, cached inside the row object for repeated keystrokes. */
    static String haystack(ContentValues w) {
        String cached = w.getAsString("_search");
        if (cached != null) return cached;
        String h = Wiring.upper(s(w, "cable") + " " + s(w, "core") + " " + Wiring.cableOf(s(w, "cable"), s(w, "core")) + " " + s(w, "harness") + " "
                + s(w, "from_point") + " " + s(w, "to_point") + " " + endText(w, true).replace(" : ", ":") + " " + endText(w, false).replace(" : ", ":") + " "
                + endText(w, true) + " " + endText(w, false) + " " + s(w, "cable_mark") + " " + s(w, "termin_a") + " " + s(w, "termin_b") + " " + s(w, "note"));
        w.put("_search", h);
        return h;
    }
    static boolean searchMatches(ContentValues w, String query) {
        String q = Wiring.upper(query);
        if (q.isEmpty()) return true;
        if (FieldRecords.addressEnds(w,q)==0) return false;
        String h = haystack(w);
        String note=Wiring.upper(s(w,"field_note"));
        for (String token : q.split("\\s+")) {
            String t = token.startsWith("-") || token.startsWith("+") ? Wiring.normPos(token) : token;
            if (!t.isEmpty() && !h.contains(t) && !note.contains(t)) return false;
        }
        return true;
    }
    /** Debounced search field: typing never re-renders the screen, only the given list. */
    static EditText searchField(MainActivity a, String hint, String value, java.util.function.Consumer<String> onChange, Runnable refill) {
        EditText e = new EditText(a); e.setHint(hint); e.setText(value); e.setSingleLine(true); e.setTextSize(16);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH); e.setBackground(a.outlined(CARD, Theme.LINE, 12)); e.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        e.setTextColor(INK); e.setHintTextColor(Theme.HINT); e.setMinHeight(a.dp(48)); e.setTypeface(Theme.medium);
        android.graphics.drawable.Drawable glass = a.getDrawable(R.drawable.ic_search).mutate(); glass.setTint(Theme.SUB);
        e.setCompoundDrawablesRelativeWithIntrinsicBounds(glass, null, null, null); e.setCompoundDrawablePadding(a.dp(8));
        e.setTooltipText(hint);
        e.addOnLayoutChangeListener((view,left,top,right,bottom,ol,ot,or,ob)->{
            int room=right-left-e.getCompoundPaddingLeft()-e.getCompoundPaddingRight();
            String shortHint=hint.startsWith("Search:")?"Wire or contact":"Connector or terminal";
            String next=e.getPaint().measureText(hint)<=room?hint:e.getPaint().measureText(shortHint)<=room?shortHint:"Search";
            if (!next.contentEquals(e.getHint())) e.setHint(next);
        });
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                onChange.accept(s.toString()); a.wireShow = MainActivity.CONNECTION_PAGE;
                if (a.pendingSearch != null) a.handler.removeCallbacks(a.pendingSearch);
                a.pendingSearch = refill; a.handler.postDelayed(refill, 250);
            }
        });
        return e;
    }

}

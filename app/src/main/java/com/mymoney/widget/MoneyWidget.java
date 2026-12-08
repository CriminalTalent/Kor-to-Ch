package com.mymoney.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MoneyWidget extends AppWidgetProvider {
    public static final String PREFS = "money";
    public static final String KEY = "data";

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) m.updateAppWidget(id, build(c));
    }

    public static void updateAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, MoneyWidget.class));
        if (ids.length == 0) return;
        RemoteViews v = build(c);
        for (int id : ids) m.updateAppWidget(id, v);
    }

    static class Item {
        final String name; final long amt; final int d; final boolean card;
        Item(String name, long amt, int d, boolean card) { this.name = name; this.amt = amt; this.d = d; this.card = card; }
    }

    static int days(String s) {
        if (s == null || s.isEmpty()) return 999;
        try { return (int) ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(s)); }
        catch (Exception e) { return 999; }
    }

    static String man(long v) {
        long a = Math.abs(v);
        String s;
        if (a >= 10000) {
            double x = a / 10000.0;
            s = (a < 1000000 && a % 10000 != 0) ? String.format(Locale.US, "%.1f", x) : String.valueOf(Math.round(x));
            if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
            s += "만원";
        } else {
            s = NumberFormat.getInstance(Locale.KOREA).format(a) + "원";
        }
        return (v < 0 ? "-" : "") + s;
    }

    static String dd(int d) { return d < 0 ? "연체" : d == 0 ? "오늘" : (d >= 999 ? "-" : "D-" + d); }

    static String nextMonth(String s) {
        LocalDate d = LocalDate.parse(s);
        return d.plusMonths(1).toString();
    }

    /** 설정의 '결제일 지나면 낸 걸로 치기'를 위젯에서도 똑같이 보여 주기 위한 날짜 */
    static String effDue(String due, boolean rollPast) {
        if (!rollPast || due == null || due.isEmpty()) return due;
        try { String d = due; int n = 0; while (days(d) < 0 && n++ < 24) d = nextMonth(d); return d; }
        catch (Exception e) { return due; }
    }

    static int pref(Item x, String priority) {
        if ("card".equals(priority)) return x.card ? 0 : 1;
        if ("phone".equals(priority)) return x.card ? 1 : 0;
        return 0;
    }

    static RemoteViews build(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        v.setOnClickPendingIntent(R.id.root, PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        v.setTextViewText(R.id.date, LocalDate.now().format(DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)));

        String raw = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null);
        if (raw == null || raw.isEmpty()) {
            v.setTextViewText(R.id.say, "앱을 열어 숫자를 넣어 주세요");
            return v;
        }
        try {
            JSONObject s = new JSONObject(raw);
            JSONObject cfg = s.optJSONObject("cfg"); if (cfg == null) cfg = new JSONObject();
            JSONObject w = cfg.optJSONObject("w"); if (w == null) w = new JSONObject();
            int keepDays = cfg.optInt("keepDays", 7), payBefore = cfg.optInt("payBefore", 3);
            String priority = cfg.optString("priority", "due");
            boolean useIncome = cfg.optBoolean("useIncome", true), rollPast = cfg.optBoolean("rollPast", false);
            boolean flat = "flat".equals(cfg.optString("theme", "pastel"));

            long cash = s.optLong("cash"), reserve = s.optLong("reserve"), incAmt = s.optLong("incAmt");
            int inc = days(s.optString("incDate", ""));
            JSONArray cards = s.optJSONArray("cards"); if (cards == null) cards = new JSONArray();
            JSONArray bills = s.optJSONArray("bills"); if (bills == null) bills = new JSONArray();

            long lim = 0, used = 0, bill = 0;
            List<Item> items = new ArrayList<>();
            for (int k = 0; k < cards.length(); k++) {
                JSONObject o = cards.getJSONObject(k);
                lim += o.optLong("limit"); used += o.optLong("used");
                long b = o.optLong("bill");
                String due = o.optString("due", "");
                if (rollPast && days(due) < 0 && days(due) != 999) { used -= b; b = 0; }
                bill += b;
                String n = o.optString("name", ""); if (n.isEmpty()) n = "카드";
                if (b > 0) items.add(new Item(n, b, days(effDue(due, rollPast)), true));
            }
            Item phone = null;
            for (int k = 0; k < bills.length(); k++) {
                JSONObject o = bills.getJSONObject(k);
                long a = o.optLong("amt");
                String n = o.optString("name", ""); if (n.isEmpty()) n = "고정비";
                Item it = new Item(n, a, days(effDue(o.optString("due", ""), rollPast)), false);
                if (phone == null || (!phone.name.matches(".*(폰|휴대|통신).*") && n.matches(".*(폰|휴대|통신).*"))) phone = it;
                if (a > 0) items.add(it);
            }
            final int K = keepDays; final String P = priority;
            items.sort((a, b) -> {
                int g = Boolean.compare(a.d > K, b.d > K); if (g != 0) return g;
                int p = Integer.compare(pref(a, P), pref(b, P)); if (p != 0) return p;
                if (a.d != b.d) return Integer.compare(a.d, b.d);
                return Boolean.compare(b.card, a.card);
            });

            long pot = cash - reserve, shortage = 0;
            List<String> pays = new ArrayList<>();
            String first = null;
            Item soonest = null;
            for (Item x : items) {
                if (soonest == null || x.d < soonest.d) soonest = x;
                boolean incBefore = useIncome && incAmt > 0 && inc >= 0 && inc < 999 && inc < x.d - 1;
                String line;
                if (x.d > keepDays || (incBefore && x.d > payBefore)) {
                    line = "킵 · " + x.name + (incBefore ? " — 수입 들어온 뒤 내도 OK" : " — 마감 " + payBefore + "일 전쯤 납부");
                } else if (pot >= x.amt) {
                    pot -= x.amt; pays.add(x.name);
                    line = (x.d <= payBefore ? "지금 납부 · " : "납부 · ") + x.name + " " + man(x.amt);
                } else {
                    long p = Math.max(pot, 0); shortage += x.amt - p; pot = 0;
                    line = "부족 · " + x.name + " " + man(x.amt - p) + " 모자람";
                }
                if (first == null) first = line;
            }
            String head = shortage > 0 ? man(shortage) + " 모자라요"
                    : !pays.isEmpty() ? "" + String.join(" → ", pays) + " 내고 " + man(pot) + " 남음"
                    : "지금은 현금 킵!";

            boolean sc = w.optBoolean("cash", true), sl = w.optBoolean("limit", true), sn = w.optBoolean("next", true),
                    sp = w.optBoolean("phone", false), ss = w.optBoolean("say", true);
            int shown = (sc ? 1 : 0) + (sl ? 1 : 0) + (sn ? 1 : 0) + (sp ? 1 : 0);
            float size = shown >= 4 ? 15f : shown == 3 ? 18f : 22f;
            v.setViewVisibility(R.id.tile_cash, sc ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.tile_limit, sl ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.tile_next, sn ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.tile_phone, sp ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.tiles, shown > 0 ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.say, ss ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.saySub, ss ? View.VISIBLE : View.GONE);
            int[] vals = {R.id.cash, R.id.limit, R.id.next, R.id.phone};
            for (int id : vals) v.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, size);
            v.setInt(R.id.tile_cash, "setBackgroundResource", flat ? R.drawable.bg_f_coral : R.drawable.bg_coral);
            v.setInt(R.id.tile_limit, "setBackgroundResource", flat ? R.drawable.bg_f_teal : R.drawable.bg_teal);
            v.setInt(R.id.tile_next, "setBackgroundResource", flat ? R.drawable.bg_f_yellow : R.drawable.bg_yellow);
            v.setInt(R.id.tile_phone, "setBackgroundResource", flat ? R.drawable.bg_f_orchid : R.drawable.bg_orchid);

            v.setTextViewText(R.id.cash, man(cash - reserve));
            v.setTextViewText(R.id.cashSub, "킵 " + man(reserve) + " 빼고");
            v.setTextViewText(R.id.limit, man(lim - used));
            v.setTextViewText(R.id.limitSub, "결제 " + man(bill));
            if (soonest != null) {
                v.setTextViewText(R.id.next, dd(soonest.d));
                v.setTextViewText(R.id.nextSub, soonest.name);
            } else {
                v.setTextViewText(R.id.next, "없음");
                v.setTextViewText(R.id.nextSub, "");
            }
            if (phone != null) {
                v.setTextViewText(R.id.phone, man(phone.amt));
                v.setTextViewText(R.id.phoneSub, dd(phone.d));
            } else {
                v.setTextViewText(R.id.phone, "-");
                v.setTextViewText(R.id.phoneSub, "");
            }
            v.setTextViewText(R.id.say, head);
            v.setTextViewText(R.id.saySub, first == null ? "" : first);
        } catch (Exception e) {
            v.setTextViewText(R.id.say, "데이터를 읽지 못했어요 · 앱을 열어 주세요");
        }
        return v;
    }
}

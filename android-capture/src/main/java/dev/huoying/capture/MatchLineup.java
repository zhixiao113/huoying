package dev.huoying.capture;

import dev.huoying.capture.CandidateCaptureSession.PlayerSide;
import dev.huoying.capture.LineupNames.Match;
import dev.huoying.recognition.NinjaName;

/** One loading episode, independent of short-lived timer sessions and delayed OCR. */
public final class MatchLineup {
    private long generation;
    private long lastLoading = -1;
    private boolean requested;
    private boolean failed;
    private Match[] cards;
    private PlayerSide side;
    private int current;
    private boolean waiting;

    public synchronized void clear() {
        generation++;
        lastLoading = -1;
        requested = failed = waiting = false;
        cards = null;
        current = 0;
        side = null;
    }

    // The regular VS monitor keeps the episode alive even after the cards are covered.
    public synchronized boolean loading(long now) {
        boolean fresh = lastLoading < 0 || now - lastLoading >= 3000;
        if (fresh) clear();
        lastLoading = now;
        return fresh;
    }

    public synchronized long request() {
        if (requested || lastLoading < 0) return -1;
        requested = true;
        return generation;
    }

    public synchronized void complete(long token, Match[] result) {
        if (!requested || token != generation) return;
        failed = result == null || result.length != 6;
        if (!failed) cards = result.clone();
    }

    public synchronized void select(PlayerSide selected) {
        if (selected != null && side != null && selected != side) {
            current = 0;
            waiting = false;
        }
        side = selected;
    }

    public void observe(CandidateCaptureSession.Stats stats, long now) {
        observe(stats.defeated(), !stats.leftBattle(now) && stats.lastConfirmedMs() == now,
                stats.benchDefeats());
    }

    public void observe(boolean defeated, boolean live) {
        observe(defeated, live, 0);
    }

    /** Bench marks are an absolute position, never an extra increment after a knockout. */
    synchronized void observe(boolean defeated, boolean live, int benchDefeats) {
        if (side == null || !requested || current == 3) return;
        if (defeated) {
            waiting = true;
            return;
        }
        if (waiting && live) {
            current = Math.min(3, current+1);
            waiting = false;
        }
        if (benchDefeats > current) {
            current = benchDefeats;
            waiting = false;
        }
    }

    /** The position comes from defeats alone. Never use raw text or a score as an identity. */
    public synchronized NinjaName confirmedEnemy() {
        if (side == null || waiting || cards == null || current >= 3) return null;
        String name = cards[side == PlayerSide.RIGHT ? 2-current : 3+current].confirmed();
        return name == null ? null : new NinjaName(name);
    }

    public synchronized int position() { return current; }

    public synchronized String describe(boolean details) {
        return describe(details, false);
    }

    public synchronized String describe(boolean details, boolean special) {
        String rule = special ? " · 掉血＋扣豆" : " · 仅查克拉";
        if (side == null) return requested ? "已采集阵容 · 等待选边" : "等待开局阵容";
        if (!requested) return "未采集到阵容" + rule;
        if (failed) return "阵容识别失败" + rule;
        if (cards == null) return "正在识别阵容" + rule;
        StringBuilder out = new StringBuilder(side == PlayerSide.RIGHT ? "敌左" : "敌右");
        out.append(rule);
        if (current == 3 || waiting && current == 2) out.append(" · 等结算");
        else if (waiting) out.append(" · 等换人");
        for (int i = 0; i < 3; i++) {
            Match card = cards[side == PlayerSide.RIGHT ? 2-i : 3+i];
            out.append(i == current && !waiting ? "\n▶ " : "\n    ").append(i+1).append("  ")
                    .append(details ? card.detail() : card.label());
        }
        return out.toString();
    }
}

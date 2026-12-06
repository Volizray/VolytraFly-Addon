/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import static meteordevelopment.meteorclient.MeteorClient.mc;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.Random;
import java.util.concurrent.atomic.AtomicLongArray;

/** Picks and rate-limits what the assistant HUD says */
final class FlightAssistant {
    private final VolytraFly fly;

    FlightAssistant(VolytraFly fly) {
        this.fly = fly;
    }

    boolean mappingWaitingForChunks;
    // schematic targeting uses autonav machinery
    boolean schematicNav;
    boolean schematicRestocking;
    // so does autohighway
    boolean highwayNav;

    Vec3 highwayAxis;

    // autonav state, true from destination picked until cancelled
    volatile boolean autonavActive;
    volatile int autonavDestX, autonavDestZ;
    static final int MAP_HIGHWAY_NONE = 0, HWY_JOINING = 1, HIGHWAY_FOLLOWING = 2;
    int mapHighwayPhase;
    double mapHwyUx, mapHwyUz, hwyEntryX, highwayEntryZ;
    // false = straight line
    boolean mapDetouring;
    // last search found nothing, every reachable cell is sealed off
    boolean mapNoRoute;
    // autonav decided the destination is unreachable
    boolean closestMode;

    // assistant state, see assistantSay()
    private static final String[] ASSISTANT_HAPPY_ENDINGS = {"~", "^^", "<3", ":3"};
    private static final String[] ASSISTANT_SORRY_ENDINGS = {"T~T", "...", ":<"};
    private static final long ASSISTANT_HAPPY_HOLD_MS = 1500;
    private static final long ASSISTANT_SORRY_HOLD_MS = 3000;
    private static final long ASSISTANT_FINAL_HOLD_MS = 7000;

    private volatile String assistantKey;
    private volatile String assistantText = "";
    private volatile boolean assistantNegative;
    private long assistantSinceMs;
    // last time highway or avoidance dodge was flying us
    private long assistantLastActiveMs;
    private String assistantLastEnding = "";
    private final Random assistantRandom = new Random();

    enum AssistantSituation {
        CHUNKS, NO_CRASH, UNLOADED_CHUNKS, RUBBERBAND_CAP, AVOIDANCE, SPEAR_PATH, BUILDING, LANDING, HEIGHT_LIMIT
    }

    private static final long ASSISTANT_SITUATION_LINGER_MS = 600;
    private static final long ASSISTANT_GENERAL_MIN_SHOW_MS = 2500;
    private final AtomicLongArray assistantSituationSeen =
        new AtomicLongArray(AssistantSituation.values().length);

    void updateAutonavAssistant() {
        // announcing a general situation instead (see getAssistantText())
        if (currentAssistantSituation(true) != null) return;

        if (mappingWaitingForChunks) {
            assistantSay("chunks", false, false, "Waiting for chunks ahead to load", "One moment");
        } else if (mapDetouring && mapNoRoute) {
            assistantSay("map-sealed", true, false, "I can't find a way out of here", "Lemme keep looking as more chunks load");
        } else if (closestMode) {
            assistantSay("map-closest", true, false, "I can't find a route to " + autonavDestX + ", " + autonavDestZ, "I'll get us as close as I can");
        } else if (highwayNav && mapDetouring) {
            assistantSay("highway-detour", false, false, "Something's in the way", "I'll find a way round it and get us back on the highway");
        } else if (highwayNav) {
            String heading = highwayHeadingName(new Vec3(mapHwyUx, 0, mapHwyUz));
            if (mapHighwayPhase == HWY_JOINING) {
                assistantSay("merging", false, false, "Merging onto the " + heading + " highway");
            } else {
                assistantSay("cruising", false, false, "Cruising along the " + heading + " highway");
            }
        } else if (schematicNav && mapDetouring) {
            assistantSay(schematicRestocking ? "schematic-restock-detour" : "schematic-detour", false, false,
                "Something's in the way", schematicRestocking ? "I'll find a way round to the shulker" : "I'll find a way round to the block");
        } else if (schematicNav && schematicRestocking) {
            assistantSay("schematic-restock", false, false, "Out of blocks to place", "Seeking the nearest shulker so you can restock");
        } else if (schematicNav) {
            assistantSay("schematic-target", false, false, "Heading for the next block", "I'll hold us just short of it so you can place it");
        } else if (mapDetouring) {
            assistantSay("map-detour", false, false, "Something's in the way", "I'm heading for the chunks nearest " + autonavDestX + ", " + autonavDestZ + " and I'll go on from there");
        } else if (mapHighwayPhase != MAP_HIGHWAY_NONE) {
            String heading = highwayHeadingName(new Vec3(mapHwyUx, 0, mapHwyUz));
            if (mapHighwayPhase == HWY_JOINING) {
                assistantSay("map-highway-join-" + heading, false, false, "Heading for the " + heading + " highway", "I'll follow it for as long as it points our way");
            } else {
                assistantSay("map-highway-follow-" + heading, false, false, "Following the " + heading + " highway");
            }
        } else {
            assistantSay("map-straight", false, false, "Flying straight to " + autonavDestX + ", " + autonavDestZ);
        }
    }

    public String getAssistantText() {
        boolean autonavFlying = autonavActive;
        boolean highway = fly.autohighway.get() || autonavFlying;
        Player player = mc.player;
        boolean flying = player != null && player.isFallFlying();
        long now = System.currentTimeMillis();

        AssistantSituation situation = flying ? currentAssistantSituation(highway) : null;
        if (situation != null) {
            // leftover highway text
            boolean stale = !highway && assistantKey != null && !assistantKey.startsWith("g-");
            assistantSayGeneral(situation, stale);
        } else if (!highway) {
            boolean holdingSituation = assistantKey != null
                && assistantKey.startsWith("g-") && !assistantKey.startsWith(ASSISTANT_BASELINE_PREFIX)
                && now - assistantSinceMs < ASSISTANT_GENERAL_MIN_SHOW_MS;
            // autonav's end-of-trip message would be replaced by the baseline one right away, hold it a while
            boolean holdingFinal = assistantKey != null
                && (assistantKey.startsWith("map-closest-end") || assistantKey.startsWith("map-highway-deadend"))
                && now - assistantSinceMs < ASSISTANT_FINAL_HOLD_MS;
            if (!holdingSituation && !holdingFinal) {
                boolean stale = assistantKey != null && !assistantKey.startsWith("g-");
                assistantSayBaseline(flying, stale);
            }
        }

        if (highway && now - assistantLastActiveMs > 1000) {
            // not on the highway right now
            if (autonavFlying && schematicNav) {
                assistantSay(schematicRestocking ? "schematic-restock-idle" : "schematic-idle", false, true,
                    schematicRestocking ? "I've picked out a shulker to restock from" : "I've picked out the next block", "Just take off and I'll fly us there");
            } else if (autonavFlying && !highwayNav) {
                assistantSay("map-idle", false, true, "Destination set to " + autonavDestX + ", " + autonavDestZ, "Just take off and I'll fly us there");
            } else {
                assistantSay("idle", false, true, "Hey there - ooh you've got Autohighway on", "Just take off and I'll guide us along the highway");
            }
        }

        String text = assistantText;
        return text.isEmpty() ? null : text;
    }

    private static final String ASSISTANT_BASELINE_PREFIX = "g-base-";

    private void assistantSayBaseline(boolean flying, boolean force) {
        if (!flying) {
            assistantSay(ASSISTANT_BASELINE_PREFIX + "ready", false, force,
                "Hey there", "Just take off and I'll keep an eye on some stuff for ya");
        } else if (fly.autoPilot.get()) {
            assistantSay(ASSISTANT_BASELINE_PREFIX + "autopilot", false, force,
                "I'll take control for now", "Sit back and enjoy the flight");
        } else if (fly.mappingMode.get()) {
            assistantSay(ASSISTANT_BASELINE_PREFIX + "mapping", false, force,
                "Mapping Mode is on", "I'll stop us periodically to let chunks load");
        } else if (fly.buildingMode.get()) {
            assistantSay(ASSISTANT_BASELINE_PREFIX + "building", false, force,
                "Building Mode is on", "I'm gonna slow us down when we get near blocks");
        } else {
            assistantSay(ASSISTANT_BASELINE_PREFIX + "flying", false, force,
                "Flying smoothly");
        }
    }

    public boolean isAssistantSorry() {
        return assistantNegative;
    }

    // mark a general situation as active
    void assistantFlag(AssistantSituation situation) {
        assistantSituationSeen.set(situation.ordinal(), System.currentTimeMillis());
    }

    // most pressing situation still going
    private AssistantSituation currentAssistantSituation(boolean highway) {
        long now = System.currentTimeMillis();
        for (AssistantSituation situation : AssistantSituation.values()) {
            if (situation == AssistantSituation.CHUNKS && highway) continue;
            if (now - assistantSituationSeen.get(situation.ordinal()) < ASSISTANT_SITUATION_LINGER_MS) return situation;
        }
        return null;
    }

    private void assistantSayGeneral(AssistantSituation situation, boolean force) {
        String key = "g-" + situation.name();
        switch (situation) {
            case CHUNKS -> assistantSay(key + fly.mappingRenderRadius.get(), false, force,
                "Waiting for chunks to load", "Render radius is " + fly.mappingRenderRadius.get());
            case NO_CRASH -> assistantSay(key, false, force,
                "Uh-oh, a threat! I'll try and keep us safe");
            case UNLOADED_CHUNKS -> assistantSay(key, false, force,
                "The chunks ahead haven't loaded yet, I'll stop us until they load");
            case RUBBERBAND_CAP -> assistantSay(key, false, force,
                "The server's speed limit might have changed briefly~ I'll cap our speed for a lil' bit to match and then speed up again");
            case AVOIDANCE -> assistantSay(key, false, force,
                "A threat is pretty close, so I'll distance us a lil' bit");
            case SPEAR_PATH -> assistantSay(key, false, force,
                "Oh no! A spear person! Lemme predict their path to avoid them better");
            case BUILDING -> assistantSay(key, false, force,
                "Blocks detected nearby! Slowing us down");
            case LANDING -> assistantSay(key, false, force,
                "Easing our descent to avoid damage");
            case HEIGHT_LIMIT -> assistantSay(key, false, force,
                "We've reached the height limit");
        }
    }

    void resetAssistant() {
        for (int i = 0; i < assistantSituationSeen.length(); i++) assistantSituationSeen.set(i, 0);
        assistantKey = null;
        assistantText = "";
        assistantNegative = false;
        assistantLastActiveMs = 0;
    }

    void assistantMarkActive() {
        assistantLastActiveMs = System.currentTimeMillis();
    }

    void assistantSay(String key, boolean negative, boolean force, String... sentences) {
        if (key.equals(assistantKey)) return;

        long now = System.currentTimeMillis();
        if (!force && assistantKey != null) {
            long hold = assistantNegative ? ASSISTANT_SORRY_HOLD_MS : ASSISTANT_HAPPY_HOLD_MS;
            boolean urgent = negative && !assistantNegative;
            if (!urgent && now - assistantSinceMs < hold) return;
        }

        StringBuilder sb = new StringBuilder();
        for (String sentence : sentences) {
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(sentence).append(assistantEnding(negative));
        }

        assistantKey = key;
        assistantNegative = negative;
        assistantSinceMs = now;
        assistantText = sb.toString();
    }

    private String assistantEnding(boolean negative) {
        String[] pool = negative ? ASSISTANT_SORRY_ENDINGS : ASSISTANT_HAPPY_ENDINGS;
        String ending;
        int guard = 0;
        do {
            ending = pool[assistantRandom.nextInt(pool.length)];
        } while (ending.equals(assistantLastEnding) && ++guard < 10);
        assistantLastEnding = ending;

        boolean attached = ending.equals("~") || ending.equals("...");
        return attached ? ending : " " + ending;
    }

    static String highwayHeadingName(Vec3 axis) {
        String ns = axis.z() < -0.1 ? "north" : axis.z() > 0.1 ? "south" : "";
        String ew = axis.x() > 0.1 ? "east" : axis.x() < -0.1 ? "west" : "";
        if (ns.isEmpty()) return ew;
        if (ew.isEmpty()) return ns;
        return ns + "-" + ew;
    }

    static Vec3 nearestHighwayDirection(double x, double z) {
        double distToXAxis = Math.abs(z);                     // line z = 0
        double distToZAxis = Math.abs(x);                     // line x = 0
        double distToDiag1 = Math.abs(z - x) / Math.sqrt(2);   // line z = x
        double distToDiag2 = Math.abs(z + x) / Math.sqrt(2);

        double nearest = Math.min(Math.min(distToXAxis, distToZAxis), Math.min(distToDiag1, distToDiag2));
        if (nearest == distToXAxis) return new Vec3(1, 0, 0);
        if (nearest == distToZAxis) return new Vec3(0, 0, 1);
        if (nearest == distToDiag1) return new Vec3(1, 0, 1);
        return new Vec3(1, 0, -1);
    }
}

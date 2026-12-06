/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

// what autonav is doing, used by the route line visual
public enum AutonavVisualState {
    // on the route or the straight line
    FLYING,
    NOT_GLIDING,
    AVOIDING,
    // holding still till chunks load
    WAITING_CHUNKS,
    // planner is running
    SEARCHING,
    // boxed in, line is just straight to the target
    NO_ROUTE
}

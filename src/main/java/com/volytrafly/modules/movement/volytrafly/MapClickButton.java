/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package com.volytrafly.modules.movement.volytrafly;

import com.mojang.blaze3d.platform.InputConstants;

public enum MapClickButton {
    Middle(InputConstants.MOUSE_BUTTON_MIDDLE),
    Right(InputConstants.MOUSE_BUTTON_RIGHT),
    Left(InputConstants.MOUSE_BUTTON_LEFT);

    final int button;

    MapClickButton(int button) {
        this.button = button;
    }
}

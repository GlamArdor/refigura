package org.figuramc.figura.utils;

import java.util.Arrays;

/**
 * Minecraft 26.x reads input through SDL3: key events carry SDL scancodes and modifier bits, mouse buttons
 * count from 1. Avatar scripts were written against GLFW numbers (space is 32, left click is 0, shift is 1),
 * so everything handed to Lua goes through here and keeps its old value.
 */
public final class GlfwCompat {
    public static final int KEY_UNKNOWN = -1;

    private static final int[] SCANCODE_TO_GLFW = new int[512];

    static {
        Arrays.fill(SCANCODE_TO_GLFW, KEY_UNKNOWN);
        for (int i = 0; i < 26; i++)
            SCANCODE_TO_GLFW[4 + i] = 'A' + i;          // a..z
        for (int i = 0; i < 9; i++)
            SCANCODE_TO_GLFW[30 + i] = '1' + i;         // 1..9
        SCANCODE_TO_GLFW[39] = '0';
        put(40, 257); // return
        put(41, 256); // escape
        put(42, 259); // backspace
        put(43, 258); // tab
        put(44, 32);  // space
        put(45, 45);  // minus
        put(46, 61);  // equals
        put(47, 91);  // [
        put(48, 93);  // ]
        put(49, 92);  // backslash
        put(50, 92);  // non-US hash
        put(51, 59);  // ;
        put(52, 39);  // '
        put(53, 96);  // `
        put(54, 44);  // ,
        put(55, 46);  // .
        put(56, 47);  // /
        put(57, 280); // caps lock
        for (int i = 0; i < 12; i++)
            put(58 + i, 290 + i); // F1..F12
        put(70, 283); // print screen
        put(71, 281); // scroll lock
        put(72, 284); // pause
        put(73, 260); // insert
        put(74, 268); // home
        put(75, 266); // page up
        put(76, 261); // delete
        put(77, 269); // end
        put(78, 267); // page down
        put(79, 262); // right
        put(80, 263); // left
        put(81, 264); // down
        put(82, 265); // up
        put(83, 282); // num lock
        put(84, 331); // kp /
        put(85, 332); // kp *
        put(86, 333); // kp -
        put(87, 334); // kp +
        put(88, 335); // kp enter
        for (int i = 0; i < 9; i++)
            put(89 + i, 321 + i); // kp 1..9
        put(98, 320); // kp 0
        put(99, 330); // kp .
        put(100, 162); // non-US backslash (world 2)
        put(101, 348); // menu
        put(103, 336); // kp =
        for (int i = 0; i < 12; i++)
            put(104 + i, 302 + i); // F13..F24
        put(224, 341); // left control
        put(225, 340); // left shift
        put(226, 342); // left alt
        put(227, 343); // left super
        put(228, 345); // right control
        put(229, 344); // right shift
        put(230, 346); // right alt
        put(231, 347); // right super
    }

    private GlfwCompat() {
    }

    private static void put(int scancode, int glfw) {
        SCANCODE_TO_GLFW[scancode] = glfw;
    }

    /** GLFW key code for an SDL scancode, -1 when GLFW had no such key. */
    public static int key(int sdlScancode) {
        return sdlScancode >= 0 && sdlScancode < SCANCODE_TO_GLFW.length ? SCANCODE_TO_GLFW[sdlScancode] : KEY_UNKNOWN;
    }

    /** GLFW modifier bits (shift 1, control 2, alt 4, super 8, caps 16, num 32) from SDL ones. */
    public static int mods(int sdlMods) {
        int mods = 0;
        if ((sdlMods & 0x0003) != 0) mods |= 0x01;
        if ((sdlMods & 0x00C0) != 0) mods |= 0x02;
        if ((sdlMods & 0x0300) != 0) mods |= 0x04;
        if ((sdlMods & 0x0C00) != 0) mods |= 0x08;
        if ((sdlMods & 0x2000) != 0) mods |= 0x10;
        if ((sdlMods & 0x1000) != 0) mods |= 0x20;
        return mods;
    }

    /** GLFW mouse button (left 0, right 1, middle 2, then 3...) from an SDL one (left 1, middle 2, right 3...). */
    public static int mouseButton(int sdlButton) {
        return switch (sdlButton) {
            case 1 -> 0;
            case 2 -> 2;
            case 3 -> 1;
            default -> sdlButton - 1;
        };
    }
}

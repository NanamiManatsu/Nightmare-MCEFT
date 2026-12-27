package io.github.nanamimanatsu.mceft.motion;

import static org.lwjgl.glfw.GLFW.*;

/** GLFW hardware positions. Do not use the current chat layout or the user's vanilla KeyMappings. */
public final class MotionDevice {
    private MotionDevice() {}

    public static String key(int code) {
        if (code >= GLFW_KEY_A && code <= GLFW_KEY_Z) return Character.toString((char) code);
        if (code >= GLFW_KEY_0 && code <= GLFW_KEY_9) return "Alpha" + (code - GLFW_KEY_0);
        if (code >= GLFW_KEY_F1 && code <= GLFW_KEY_F12) return "F" + (code - GLFW_KEY_F1 + 1);
        return switch (code) {
            case GLFW_KEY_TAB -> "Tab";
            case GLFW_KEY_CAPS_LOCK -> "CapsLock";
            case GLFW_KEY_SPACE -> "Space";
            case GLFW_KEY_LEFT_SHIFT -> "LeftShift";
            case GLFW_KEY_RIGHT_SHIFT -> "RightShift";
            case GLFW_KEY_LEFT_ALT -> "LeftAlt";
            case GLFW_KEY_RIGHT_ALT -> "RightAlt";
            case GLFW_KEY_LEFT_CONTROL -> "LeftControl";
            case GLFW_KEY_RIGHT_CONTROL -> "RightControl";
            case GLFW_KEY_PAGE_UP -> "PageUp";
            case GLFW_KEY_PAGE_DOWN -> "PageDown";
            case GLFW_KEY_DELETE -> "Delete";
            case GLFW_KEY_HOME -> "Home";
            case GLFW_KEY_PRINT_SCREEN -> "SysReq";
            case GLFW_KEY_GRAVE_ACCENT -> "BackQuote";
            case GLFW_KEY_UP -> "UpArrow";
            case GLFW_KEY_DOWN -> "DownArrow";
            case GLFW_KEY_LEFT -> "LeftArrow";
            case GLFW_KEY_RIGHT -> "RightArrow";
            default -> null;
        };
    }

    public static String button(int index) {
        return index >= 0 && index <= GLFW_MOUSE_BUTTON_LAST ? "Mouse" + index : null;
    }
}

package dev.sculk.ctlbridge;

/** SDL3 event types 0x600-0x6FF are joystick and gamepad events. */
public final class Ranges {
    public static final int CONTROLLER_FIRST = 0x600;
    public static final int CONTROLLER_LAST = 0x6FF;
    private Ranges() {}
}

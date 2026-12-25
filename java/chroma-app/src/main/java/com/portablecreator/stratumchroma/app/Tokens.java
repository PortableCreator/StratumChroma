package com.portablecreator.stratumchroma.app;

/** Generated from design/tokens.json by java/tools (./gradlew :tools:tokens). Do not edit. */
public final class Tokens {
    private Tokens() {}

    /** Icon-to-text gap, swatch chip gap. */
    public static final double SPACE_1 = 4;

    /** Label to control, row padding block, gaps inside controls. */
    public static final double SPACE_2 = 8;

    /** Column inner padding, row padding inline. */
    public static final double SPACE_3 = 12;

    /** Between setting groups inside a column. */
    public static final double SPACE_4 = 16;

    /** Empty-state padding, dialog padding. */
    public static final double SPACE_6 = 24;

    /** Swatch chips, ticks, badges. */
    public static final double RADIUS_SM = 2;

    /** Buttons, inputs, segments, list rows (Windows 11 control radius). */
    public static final double RADIUS_MD = 4;

    /** Viewports, flyouts, dialogs. */
    public static final double RADIUS_LG = 8;

    /** Custom title bar height (Windows caption buttons sit at the right). */
    public static final double TITLEBAR_H = 32;

    /** Buttons, inputs, segmented controls. */
    public static final double CONTROL_H = 28;

    /** Image/project list rows and swatch rows. */
    public static final double ROW_H = 40;

    /** Column 1, Import/Projects. Fixed; collapses to a 48px icon rail under 1280px window width. */
    public static final double COL_LIBRARY = 232;

    /** Column 2, Image/Model settings. Fixed, scrolls vertically. */
    public static final double COL_SETTINGS = 288;

    /** Minimum window width; the two preview columns share what remains 1:1. */
    public static final double WINDOW_MIN = 1100;

    /** The Projects rail, collapsed (#150). */
    public static final double COL_RAIL = 48;

    /** Layers + Model settings (#150). Fixed; Model settings scrolls. */
    public static final double COL_LAYERS = 288;

    /** Image + Properties: the selected layer alone, then its settings (#150). Fixed; Properties scrolls. */
    public static final double COL_IMAGE = 264;

    /** Hover and segment changes: a control's fill eases to its new color. None under reduced motion. */
    public static final double MOTION_HOVER = 120;

    /** Something moving to a new place: the tour's cut-out between steps, the model view's presets and double-click reset, the model easing back from its render turn. At once under reduced motion. */
    public static final double MOTION_MOVE = 150;

    /** How long the pointer rests on a control before its tooltip (an icon button's name, a chip's color) shows. */
    public static final double TIP_DELAY = 500;

    /** How long the pointer rests on a HelpTip's button before its explanation shows: almost at once, since the button is there to be asked. */
    public static final double HELP_DELAY = 150;

    /** Panels changing size: opening and closing the image editor (#226). Ease-out; instant under reduced motion. */
    public static final double MOTION_LAYOUT = 220;
}

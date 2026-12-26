package com.paras.scrollguard;

/** Everything the hidden screen helper can be asked for. There is no command for files, apps or settings, and none that takes free text. */
interface IScreen {
    /** Shizuku calls this when the helper should end. */
    void destroy() = 16777114;
    /** Makes the hidden screen and returns its number, or 0. It goes away with [owner], after ten minutes, or with close. */
    int open(IBinder owner, int width, int height, int dpi) = 1;
    void close() = 2;
    /** Moves the app from the hidden screen to the one the person sees, just as it is. */
    boolean show() = 3;
}

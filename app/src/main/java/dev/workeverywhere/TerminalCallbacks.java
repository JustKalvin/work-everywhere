package dev.workeverywhere;

import android.util.Log;

// TerminalSessionClient and TerminalViewClient share this diagnostic interface.
// Transcript and login details stay inside the terminal.
class TerminalCallbacks {
    public void logError(String tag, String message) { Log.e(tag, "Terminal error"); }
    public void logWarn(String tag, String message) { }
    public void logInfo(String tag, String message) { }
    public void logDebug(String tag, String message) { }
    public void logVerbose(String tag, String message) { }
    public void logStackTraceWithMessage(String tag, String message, Exception e) { Log.e(tag, e.getClass().getSimpleName()); }
    public void logStackTrace(String tag, Exception e) { Log.e(tag, e.getClass().getSimpleName()); }
}

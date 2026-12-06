package com.rb.mpiapp;

import android.os.Handler;

import org.json.JSONObject;

/**
 * What the navigation and data code needs from the screen that hosts the MPI website:
 * run page-script calls in the window the user is on, log events, and schedule work.
 */
interface SiteBridge {

    /** Result of a page-script call, parsed from JSON (null if the call failed). */
    interface Cb {
        void on(JSONObject o);
    }

    /** Runs an expression from mpi.js in the current site window. */
    void js(String expr, Cb cb);

    /** Makes sure mpi.js is loaded in the current site window. */
    void inject();

    Handler handler();

    /** A real finger tap at a page position (CSS pixels) in the current site window. */
    void tap(float cssX, float cssY);

    /** Adds a line to the event log shown in Test connection and support details. */
    void log(String msg);
}

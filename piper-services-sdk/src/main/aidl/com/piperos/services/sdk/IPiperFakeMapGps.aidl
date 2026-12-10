package com.piperos.services.sdk;

import android.os.Bundle;

/** Fake Map GPS actions exposed by the PiperOS Tool Binder API. */
interface IPiperFakeMapGps {
    Bundle invoke(String action, in Bundle arguments);
}

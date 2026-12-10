package com.piperos.services.sdk;

import android.os.Bundle;

/** View Remote actions exposed by the PiperOS Tool Binder API. */
interface IPiperViewRemote {
    Bundle invoke(String action, in Bundle arguments);
}

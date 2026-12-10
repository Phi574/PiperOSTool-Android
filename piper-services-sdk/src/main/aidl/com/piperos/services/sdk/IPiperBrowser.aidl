package com.piperos.services.sdk;

import android.os.Bundle;

/** Browser actions exposed by the PiperOS Tool Binder API. */
interface IPiperBrowser {
    Bundle invoke(String action, in Bundle arguments);
}

package com.piperos.services.sdk;

import android.os.Bundle;

/** Authentication actions exposed by the PiperOS Tool Binder API. */
interface IPiperAuthentication {
    Bundle invoke(String action, in Bundle arguments);
}

package com.piperos.services.sdk;

import android.os.Bundle;

/** Media actions exposed by the PiperOS Tool Binder API. */
interface IPiperMedia {
    Bundle invoke(String action, in Bundle arguments);
}

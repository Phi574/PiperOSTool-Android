package com.piperos.services.sdk;

import android.os.Bundle;

/** File operations exposed by the PiperOS Tool Binder API. */
interface IPiperFiles {
    Bundle invoke(String action, in Bundle arguments);
}

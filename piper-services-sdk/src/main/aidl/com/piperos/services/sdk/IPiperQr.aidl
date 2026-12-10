package com.piperos.services.sdk;

import android.os.Bundle;

/** QR actions exposed by the PiperOS Tool Binder API. */
interface IPiperQr {
    Bundle invoke(String action, in Bundle arguments);
}

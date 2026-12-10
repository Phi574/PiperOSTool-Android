package com.piperos.services.sdk;

import android.os.Bundle;

/** Two-factor authentication actions exposed by the PiperOS Tool Binder API. */
interface IPiperTwoFactor {
    Bundle invoke(String action, in Bundle arguments);
}

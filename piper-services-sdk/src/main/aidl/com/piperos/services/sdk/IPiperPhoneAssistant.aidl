package com.piperos.services.sdk;

import android.os.Bundle;

/** Phone Assistant actions exposed by the PiperOS Tool Binder API. */
interface IPiperPhoneAssistant {
    Bundle invoke(String action, in Bundle arguments);
}

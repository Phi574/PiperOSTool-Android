package com.piperos.services.sdk;

import android.os.Bundle;

/** ADB actions exposed by the PiperOS Tool Binder API. */
interface IPiperAdb {
    Bundle invoke(String action, in Bundle arguments);
}

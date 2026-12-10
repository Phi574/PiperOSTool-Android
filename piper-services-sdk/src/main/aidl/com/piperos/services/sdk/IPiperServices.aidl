package com.piperos.services.sdk;

import android.os.Bundle;
import com.piperos.services.sdk.IPiperOSTool;

interface IPiperServices {
    Bundle request(String operation, in Bundle payload);
    IPiperOSTool getPiperOSTool();
}

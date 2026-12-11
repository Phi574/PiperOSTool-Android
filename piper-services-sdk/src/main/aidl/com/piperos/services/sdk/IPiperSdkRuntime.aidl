package com.piperos.services.sdk;

import android.os.Bundle;

interface IPiperSdkRuntime {
    Bundle health();
    Bundle authorizeOperation(String feature, String operation, String requestId);
}

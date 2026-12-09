package com.piperos.services.sdk;

import android.os.Bundle;

interface IPiperServices {
    Bundle request(String operation, in Bundle payload);
}

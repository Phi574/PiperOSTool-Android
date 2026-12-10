package com.piperos.services.sdk;

import android.os.Bundle;
import com.piperos.services.sdk.IPiperAuthentication;
import com.piperos.services.sdk.IPiperBrowser;
import com.piperos.services.sdk.IPiperQr;
import com.piperos.services.sdk.IPiperMedia;
import com.piperos.services.sdk.IPiperTwoFactor;
import com.piperos.services.sdk.IPiperFakeMapGps;
import com.piperos.services.sdk.IPiperViewRemote;
import com.piperos.services.sdk.IPiperAdb;
import com.piperos.services.sdk.IPiperFiles;
import com.piperos.services.sdk.IPiperPhoneAssistant;

/**
 * Root Binder contract for the PiperOS Tool feature APIs.
 * Each accessor returns a feature-scoped endpoint. Implementations must validate
 * the caller identity and authorize every action at the endpoint boundary.
 */
interface IPiperOSTool {
    int getApiVersion();
    Bundle getHealth();

    IPiperAuthentication getAuthentication();
    IPiperBrowser getBrowser();
    IPiperQr getQr();
    IPiperMedia getMedia();
    IPiperTwoFactor getTwoFactor();
    IPiperFakeMapGps getFakeMapGps();
    IPiperViewRemote getViewRemote();
    IPiperAdb getAdb();
    IPiperFiles getFiles();
    IPiperPhoneAssistant getPhoneAssistant();
}

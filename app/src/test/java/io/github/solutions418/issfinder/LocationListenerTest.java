package io.github.solutions418.issfinder;

import static org.junit.Assert.assertEquals;

import android.location.LocationListener;
import android.os.Bundle;

import java.lang.reflect.Field;

import org.junit.Test;

/**
 * Android 10 and older have no default bodies for LocationListener's
 * provider/status methods, so the app's listener must declare them itself
 * (a lambda would crash when location is switched on or off).
 */
public class LocationListenerTest {

    @Test
    public void listenerImplementsEveryMethod() throws Exception {
        Field f = MainActivity.class.getDeclaredField("locationListener");
        assertEquals(LocationListener.class, f.getType());
        // Instantiate the declaring class's listener type without an activity:
        // check the anonymous class itself declares all four methods.
        Class<?> cls = null;
        for (Class<?> c : MainActivity.class.getDeclaredClasses()) {
            if (LocationListener.class.isAssignableFrom(c)) cls = c;
        }
        if (cls == null) {
            // Anonymous classes aren't "declared classes"; find MainActivity$N.
            for (int i = 1; i < 50 && cls == null; i++) {
                try {
                    Class<?> c = Class.forName(MainActivity.class.getName() + "$" + i);
                    if (LocationListener.class.isAssignableFrom(c)) cls = c;
                } catch (ClassNotFoundException ignored) {
                }
            }
        }
        if (cls == null) throw new AssertionError("location listener is not a real class (lambda?)");
        cls.getDeclaredMethod("onLocationChanged", android.location.Location.class);
        cls.getDeclaredMethod("onStatusChanged", String.class, int.class, Bundle.class);
        cls.getDeclaredMethod("onProviderEnabled", String.class);
        cls.getDeclaredMethod("onProviderDisabled", String.class);
    }
}

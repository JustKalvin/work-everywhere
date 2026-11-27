package dev.workeverywhere;

import android.Manifest;
import android.app.Application;
import com.journeyapps.barcodescanner.CaptureActivity;
import com.journeyapps.barcodescanner.ScanOptions;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertArrayEquals;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class LaptopScannerTest {
    @Test public void scannerCanAskForCameraAccessOnFirstUse() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA);
        try (ActivityController<CaptureActivity> scanner = Robolectric.buildActivity(CaptureActivity.class,
                new ScanOptions().createScanIntent(app)).setup()) {
            assertArrayEquals(new String[]{Manifest.permission.CAMERA},
                    shadowOf(scanner.get()).getLastRequestedPermission().requestedPermissions);
        }
    }
}

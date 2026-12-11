package io.github.thiesi.chitchat.testing;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** Another app's Share: one file with a right to read it, to the package named in "target". */
public final class ShareFixtureActivity extends Activity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            Uri file = Uri.parse("content://io.github.thiesi.chitchat.sharefixture/minutes");
            Intent share = new Intent(Intent.ACTION_SEND).setType("application/pdf").setPackage(getIntent().getStringExtra("target"))
                .putExtra(Intent.EXTRA_STREAM, file).putExtra(Intent.EXTRA_TEXT, "The minutes")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            share.setClipData(ClipData.newRawUri(null, file));
            startActivity(share);
        }
        finish();
    }
}

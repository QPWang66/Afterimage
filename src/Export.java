package ca.qp.afterimage;

import android.content.*;
import java.io.File;

public final class Export extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (!"ca.qp.afterimage.EXPORT".equals(intent.getAction())) return;
    String token = intent.getStringExtra("snapshot");
    if (token == null || !token.matches("[a-f0-9]{32}")) return;
    PendingResult pending = goAsync();
    new Thread(
            () -> {
              Library lib = new Library(context);
              try {
                lib.snapshot(new File(context.getFilesDir(), "export-" + token + ".jsonl"));
                pending.setResultCode(1);
              } catch (Exception ex) {
                pending.setResultCode(0);
              } finally {
                lib.close();
                pending.finish();
              }
            })
        .start();
  }
}

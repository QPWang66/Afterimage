package ca.qp.afterimage;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.MGF1ParameterSpec;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** Only the selected TV's application key can unwrap the poster credential. */
public final class MovieToken extends BroadcastReceiver {
  private static final String ALIAS = "afterimage.movie";
  private static final String FIELD = "tmdb.sealed";
  private static final OAEPParameterSpec OAEP =
      new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT);

  private static KeyStore store() throws Exception {
    KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
    keys.load(null);
    return keys;
  }

  private static synchronized PublicKey publicKey() throws Exception {
    KeyStore keys = store();
    if (keys.containsAlias(ALIAS)) return keys.getCertificate(ALIAS).getPublicKey();
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
    generator.initialize(
        new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(4096)
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            .build());
    return generator.generateKeyPair().getPublic();
  }

  private static String open(String sealed) throws Exception {
    Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
    cipher.init(Cipher.DECRYPT_MODE, store().getKey(ALIAS, null), OAEP);
    String token =
        new String(
            cipher.doFinal(Base64.decode(sealed, Base64.NO_WRAP)), StandardCharsets.US_ASCII);
    if (!token.matches("eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+")) throw new SecurityException();
    return token;
  }

  static boolean configured(Home home) {
    return home.prefs.contains(FIELD);
  }

  static void remove(Home home) {
    home.prefs.edit().remove(FIELD).apply();
  }

  static String read(Home home) throws Exception {
    return open(home.prefs.getString(FIELD, ""));
  }

  private static boolean install(Context context, String sealed) throws Exception {
    String token = open(sealed);
    HttpURLConnection conn =
        (HttpURLConnection) new URL("https://api.themoviedb.org/3/authentication").openConnection();
    conn.setRequestProperty("Authorization", "Bearer " + token);
    conn.setInstanceFollowRedirects(false);
    conn.setConnectTimeout(3000);
    conn.setReadTimeout(4000);
    try {
      if (conn.getResponseCode() != 200) return false;
    } finally {
      conn.disconnect();
    }
    return context.getSharedPreferences("launcher", 0).edit().putString(FIELD, sealed).commit();
  }

  static void enter(Home home, String token) {
    home.lookups.execute(
        () -> {
          boolean saved = false;
          try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey(), OAEP);
            saved =
                install(
                    home,
                    Base64.encodeToString(
                        cipher.doFinal(token.getBytes(StandardCharsets.US_ASCII)), Base64.NO_WRAP));
          } catch (Exception ignored) {
          }
          String message = saved ? "TMDB connected" : "Check the token and TV connection";
          home.runOnUiThread(
              () -> {
                if (!home.isDestroyed()) home.notice(message);
              });
        });
  }

  @Override
  public void onReceive(Context context, Intent intent) {
    if (!"ca.qp.afterimage.MOVIE_TOKEN".equals(intent.getAction())) return;
    PendingResult pending = goAsync();
    String sealed = intent.getStringExtra("sealed");
    new Thread(
            () -> {
              try {
                if (sealed == null) {
                  pending.setResultData(
                      Base64.encodeToString(publicKey().getEncoded(), Base64.NO_WRAP));
                  pending.setResultCode(1);
                } else pending.setResultCode(install(context, sealed) ? 1 : 0);
              } catch (Exception e) {
                pending.setResultCode(0);
              } finally {
                pending.finish();
              }
            },
            "movie-token")
        .start();
  }
}

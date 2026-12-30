import com.android.apksig.ApkSigner;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipFile;

/** Sign only a byte-for-byte equivalent repack of an already verified release. */
class RecompressApk {
    static void checkContents(Path original, Path repacked) throws IOException {
        try (var before = new ZipFile(original.toFile()); var after = new ZipFile(repacked.toFile())) {
            if (before.size() != after.size()) throw new IOException("APK entry count changed");
            var entries = before.entries();
            while (entries.hasMoreElements()) {
                var src = entries.nextElement();
                var dst = after.getEntry(src.getName());
                if (dst == null || src.getMethod() != dst.getMethod() || src.getSize() != dst.getSize())
                    throw new IOException("APK entry changed: " + src.getName());
                try (var a = before.getInputStream(src); var b = after.getInputStream(dst)) {
                    if (!Arrays.equals(a.readAllBytes(), b.readAllBytes()))
                        throw new IOException("APK content changed: " + src.getName());
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]), original = Path.of(args[1]);
        Path aligned = Path.of(args[2]), signed = Path.of(args[3]);
        checkContents(original, aligned);

        // Use the same local signing configuration as Gradle. No secrets in process arguments.
        var config = new Properties();
        try (var in = Files.newInputStream(root.resolve("keystore.properties"))) {
            config.load(in);
        }
        var store = KeyStore.getInstance(root.resolve(config.getProperty("storeFile")).toFile(),
                config.getProperty("storePassword").toCharArray());
        var alias = config.getProperty("keyAlias");
        var key = (PrivateKey) store.getKey(alias, config.getProperty("keyPassword").toCharArray());
        var cert = (X509Certificate) store.getCertificate(alias);
        var signer = new ApkSigner.SignerConfig.Builder("CourseTable", key, List.of(cert)).build();
        new ApkSigner.Builder(List.of(signer))
                .setInputApk(aligned.toFile()).setOutputApk(signed.toFile())
                .setV1SigningEnabled(false).setV2SigningEnabled(true)
                .setV3SigningEnabled(false).setV4SigningEnabled(false)
                .build().sign();
        checkContents(original, signed);
    }
}

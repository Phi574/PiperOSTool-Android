import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Run locally with the release keystore. Only public material is written to the repository. */
class SignIntegrityPolicy {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get("").toAbsolutePath();
        Path propsPath = Paths.get(System.getProperty("user.home"), ".android", "PiperOS", "signing.properties");
        Properties props = new Properties();
        try (var in = Files.newInputStream(propsPath)) { props.load(in); }
        Path store = Paths.get(props.getProperty("storeFile"));
        if (!store.isAbsolute()) store = root.resolve("app").resolve(store).normalize();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(store)) { ks.load(in, props.getProperty("storePassword").toCharArray()); }
        String alias = props.getProperty("keyAlias");
        byte[] cert = ks.getCertificate(alias).getEncoded();
        String hash = HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(cert));
        if (!hash.equals("2146EE0C106ED02C127BCFFF4187C433D9FBDC310B8CE1FE0ED0184B33556B36"))
            throw new SecurityException("Unexpected release root certificate");
        PrivateKey key = (PrivateKey) ks.getKey(alias, props.getProperty("keyPassword").toCharArray());
        Path policy = root.resolve("security/piper-integrity-policy.json");
        byte[] data = Files.readAllBytes(policy);
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(data);
        byte[] signature = signer.sign();
        Signature check = Signature.getInstance("SHA256withRSA");
        check.initVerify(ks.getCertificate(alias));
        check.update(data);
        if (!check.verify(signature)) throw new SecurityException("Policy signature failed");
        Files.write(root.resolve("security/piper-integrity-policy.sig"), signature);
        Path assets = root.resolve("app/src/main/assets");
        Files.createDirectories(assets);
        Files.write(assets.resolve("piper-integrity-policy.json"), data);
        Files.write(assets.resolve("piper-integrity-policy.sig"), signature);
        Files.write(assets.resolve("piper-integrity-root.cer"), cert);
        System.out.println("Signed policy and exported public certificate.");
    }
}
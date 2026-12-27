package ua.obs.ticket.realtime;

import java.io.Writer;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Date;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemWriter;

public final class RealtimeTestCertificates {
    public final Path ca;
    public final Path serverCertificate;
    public final Path serverKey;
    public final Path clientCertificate;
    public final Path clientKey;

    public RealtimeTestCertificates(Path directory) throws Exception {
        KeyPair root = keyPair();
        X509Certificate rootCertificate = certificate("Root", root, root, null, true, false);
        KeyPair server = keyPair();
        KeyPair client = keyPair();
        ca = pem(directory.resolve("ca.crt"), "CERTIFICATE", rootCertificate.getEncoded());
        serverCertificate = pem(directory.resolve("server.crt"), "CERTIFICATE",
                certificate("localhost", server, root, rootCertificate, false, true).getEncoded());
        serverKey = pem(directory.resolve("server.key"), "PRIVATE KEY", server.getPrivate().getEncoded());
        clientCertificate = pem(directory.resolve("client.crt"), "CERTIFICATE",
                certificate("ticket-service", client, root, rootCertificate, false, false).getEncoded());
        clientKey = pem(directory.resolve("client.key"), "PRIVATE KEY", client.getPrivate().getEncoded());
    }

    private static KeyPair keyPair() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static X509Certificate certificate(String commonName, KeyPair subject, KeyPair issuer,
                                                X509Certificate issuerCertificate, boolean root, boolean server) throws Exception {
        X500Name name = new X500Name("CN=" + commonName);
        X500Name issuerName = issuerCertificate == null ? name
                : new X500Name(issuerCertificate.getSubjectX500Principal().getName());
        Instant now = Instant.now();
        var builder = new JcaX509v3CertificateBuilder(issuerName, new BigInteger(128, new SecureRandom()).abs(),
                Date.from(now.minusSeconds(60)), Date.from(now.plusSeconds(3600)), name, subject.getPublic());
        builder.addExtension(Extension.basicConstraints, true, new BasicConstraints(root));
        builder.addExtension(Extension.keyUsage, true,
                new KeyUsage(root ? KeyUsage.keyCertSign | KeyUsage.cRLSign : KeyUsage.digitalSignature | KeyUsage.keyEncipherment));
        if (!root) {
            builder.addExtension(Extension.extendedKeyUsage, false,
                    new ExtendedKeyUsage(server ? KeyPurposeId.id_kp_serverAuth : KeyPurposeId.id_kp_clientAuth));
            builder.addExtension(Extension.subjectAlternativeName, false, new GeneralNames(new GeneralName(
                    server ? GeneralName.dNSName : GeneralName.uniformResourceIdentifier,
                    server ? "localhost" : "spiffe://obs/ticket-service")));
        }
        return new JcaX509CertificateConverter().getCertificate(builder.build(
                new JcaContentSignerBuilder("SHA256withRSA").build(issuer.getPrivate())));
    }

    private static Path pem(Path path, String type, byte[] value) throws Exception {
        try (Writer writer = Files.newBufferedWriter(path); PemWriter pem = new PemWriter(writer)) {
            pem.writeObject(new PemObject(type, value));
        }
        return path;
    }
}

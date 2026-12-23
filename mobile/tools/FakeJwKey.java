import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Arrays;
import java.util.Base64;

/** 只生成本地假教务站的临时测试密钥；不读取或连接任何真实账号。 */
public class FakeJwKey {
    private static String b64(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes[0] == 0) bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        return Base64.getEncoder().encodeToString(bytes);
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("请传入 build 目录下的输出 JSON 路径");
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var pub = (RSAPublicKey) pair.getPublic();
        var priv = (RSAPrivateKey) pair.getPrivate();
        var path = Path.of(args[0]).toAbsolutePath();
        Files.createDirectories(path.getParent());
        Files.writeString(path, "{\"modulus\":\"" + b64(pub.getModulus()) + "\",\"exponent\":\"" + b64(pub.getPublicExponent()) + "\",\"private_exponent\":\"" + b64(priv.getPrivateExponent()) + "\"}");
        System.out.println("已生成本地假站专用的临时 RSA 测试密钥");
    }
}

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 一次性工具：生成种子数据用的 BCrypt 密码哈希。
 * 运行：java -cp "tools/lib/*" tools/GenAdminHash.java <明文密码>
 */
public class GenAdminHash {

    public static void main(String[] args) {
        String raw = args.length > 0 ? args[0] : "admin123";
        String hash = new BCryptPasswordEncoder().encode(raw);
        System.out.println(hash);
    }
}

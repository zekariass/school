import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

/**
 * Prints the argon2id hash of the password given as the first argument, in exactly the format the API stores
 * (IdentityConfig: Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8()). The seed script uses it once per run so that every
 * throw-away load-test account shares one hash instead of paying for hundreds of thousands of them.
 * Run by seed.sh with the jars of the backend's local Maven repository; nothing here is part of the application.
 */
public class HashPassword {

	public static void main(String[] args) {
		System.out.println(Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode(args[0]));
	}

}

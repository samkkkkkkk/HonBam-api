package com.example.HonBam;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import com.example.HonBam.common.TestContainerConfig;

import java.security.SecureRandom;
import java.util.Base64;

class HonBamApplicationTests extends TestContainerConfig {

	@Test
	void contextLoads() {
	}

	@Test
	@DisplayName("토큰 서명 해시값 생성하기")
	void makeSecretKey() {
		SecureRandom random = new SecureRandom();
		byte[] key = new byte[64]; // 64byte -> 512bit
		random.nextBytes(key);
		String encodedKey = Base64.getEncoder().encodeToString(key);
		System.out.println("\n\n\n");
		System.out.println("encodedKey = " + encodedKey);
		System.out.println("\n\n\n");
	}

}

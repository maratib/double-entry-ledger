package com.vrtx.ledger;

import com.vrtx.ledger.config.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@SpringBootTest
@Import(TestcontainersConfig.class)
class LedgerApplicationTests {

	@Test
	void contextLoads() {
	}

}

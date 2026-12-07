package plugins.Freetalk.ui.web;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Tests {@link CreateIdentityWizard#parseStep(String)}. */
public final class CreateIdentityWizardTest {

	@Test public void testValidSteps() {
		for(int step = 1; step <= CreateIdentityWizard.LAST_STEP; ++step)
			assertEquals(step, CreateIdentityWizard.parseStep(Integer.toString(step)));
	}

	@Test public void testNotSet() {
		assertEquals(1, CreateIdentityWizard.parseStep(null));
	}

	@Test public void testNotANumber() {
		assertEquals(1, CreateIdentityWizard.parseStep(""));
		assertEquals(1, CreateIdentityWizard.parseStep("x"));
		assertEquals(1, CreateIdentityWizard.parseStep("2x"));
		assertEquals(1, CreateIdentityWizard.parseStep(" 2"));
		assertEquals(1, CreateIdentityWizard.parseStep("99999999999999999999"));
	}

	@Test public void testOutOfRange() {
		assertEquals(1, CreateIdentityWizard.parseStep("0"));
		assertEquals(1, CreateIdentityWizard.parseStep("-1"));
		assertEquals(1, CreateIdentityWizard.parseStep(Integer.toString(CreateIdentityWizard.LAST_STEP + 1)));
		assertEquals(1, CreateIdentityWizard.parseStep("10"));
		assertEquals(1, CreateIdentityWizard.parseStep(Integer.toString(Integer.MIN_VALUE)));
	}
}

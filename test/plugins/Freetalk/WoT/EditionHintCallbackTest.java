/* This code is part of Freenet. It is distributed under the GNU General
 * Public License, version 2 (or at your option any later version). See
 * http://www.gnu.org/ for further details of the GPL. */
package plugins.Freetalk.WoT;

import static org.junit.Assert.assertTrue;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;

import org.junit.Test;

public final class EditionHintCallbackTest {

	/** Else a request which is still running keeps Freetalk in memory after it was unloaded. */
	@Test public void testDoesNotKeepFreetalkInMemory() {
		for(Field field : EditionHintCallback.class.getDeclaredFields()) {
			assertTrue(field + " must be weak or primitive",
				field.isSynthetic() || field.getType() == WeakReference.class || field.getType().isPrimitive());
		}
	}

	/** The request finishes after Freetalk was unloaded. */
	@Test public void testSuccessAfterUnloading() {
		final EditionHintCallback callback = new EditionHintCallback(null, null, 5);
		callback.success(null, null);
		callback.dnf(null, null, null);
		callback.failed(null, null, null);
	}
}

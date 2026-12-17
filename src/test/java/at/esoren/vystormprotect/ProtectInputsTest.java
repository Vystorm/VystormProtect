package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProtectInputsTest {
    @Test void givenTakenFirstNames_whenAskingForTheNext_thenTheFirstFreeNumberIsUsed() {
        assertEquals("area-1", ProtectInputs.nextName(Set.of()));
        assertEquals("area-3", ProtectInputs.nextName(Set.of("area-1", "area-2")));
    }

    @Test void givenAnExistingName_whenCheckingANewArea_thenItIsRefusedAsExisting() {
        assertEquals("exists", ProtectInputs.nameProblem(" Garden ", Set.of("garden")));
    }

    @Test void givenText_whenReadingANumber_thenOnlyWholeNumbersCount() {
        assertEquals(12, ProtectInputs.number(" 12 "));
        assertNull(ProtectInputs.number("twelve"));
        assertNull(ProtectInputs.number(null));
    }

    @Test void givenDurations_whenReading_thenForeverIsZeroAndJunkIsMinusOne() {
        assertEquals(0, ProtectInputs.length("forever"));
        assertEquals(3600, ProtectInputs.length("1h"));
        assertEquals(-1, ProtectInputs.length("5y"));
    }

    @Test void givenADismissedHint_whenDeciding_thenItStaysHidden() {
        assertTrue(ProtectInputs.showHint(true, 0, true, false));
        assertFalse(ProtectInputs.showHint(true, 0, true, true));
    }
}

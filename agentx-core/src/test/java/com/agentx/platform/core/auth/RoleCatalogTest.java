package com.agentx.platform.core.auth;

import com.agentx.platform.core.error.PlatformException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoleCatalogTest {

    @Test
    void emptyCatalogPreservesLegacyUnrestrictedRoleNames() {
        RoleCatalog catalog = new RoleCatalog(List.of());
        assertFalse(catalog.isRestricted());
        assertTrue(catalog.roles().isEmpty());
        assertTrue(catalog.allows("custom-role"));
        assertDoesNotThrow(() -> catalog.requireAllowed(List.of("anything")));
    }

    @Test
    void restrictedCatalogSortsAllowsSubsetsAndRejectsUnknownOrInvalidEntries() {
        RoleCatalog catalog = new RoleCatalog(List.of("auditor", "approver"));
        assertTrue(catalog.isRestricted());
        assertEquals(List.of("approver", "auditor"), catalog.roles());
        assertTrue(catalog.allows("approver"));
        assertFalse(catalog.allows("admin"));
        assertDoesNotThrow(() -> catalog.requireAllowed(List.of("auditor", "approver")));
        PlatformException denied = assertThrows(PlatformException.class,
            () -> catalog.requireAllowed(List.of("approver", "admin")));
        assertEquals(PlatformException.Code.INVALID_REQUEST, denied.code());

        for (List<String> invalid : List.of(
            List.of(""),
            List.of("1bad"),
            List.of("bad role"),
            List.of("approver", "approver"),
            tooManyRoles()
        )) {
            assertThrows(IllegalArgumentException.class, () -> new RoleCatalog(invalid), invalid.toString());
        }
    }

    private static List<String> tooManyRoles() {
        List<String> roles = new ArrayList<>();
        for (int index = 0; index <= 64; index++) roles.add("role" + index);
        return roles;
    }
}

package com.tabletophelper.encounter.map;

import org.springframework.dao.DataIntegrityViolationException;

import java.util.Locale;

/**
 * The words for a save the database refused because something changed at the same moment (D246): an image the
 * unused-image cleanup deleted meanwhile, a name another save took, or anything else, told by the constraint it broke.
 */
final class Clashes {

    static final String IMAGE_GONE = "That image is no longer available. Please upload it again.";
    static final String NAME_TAKEN = "The map library already has a map with that name";

    private Clashes() {
    }

    /** Whether the refusal names the constraint. */
    static boolean broke(DataIntegrityViolationException clash, String constraint) {
        String message = clash.getMostSpecificCause().getMessage();
        return message != null && message.toLowerCase(Locale.ROOT).contains(constraint);
    }
}

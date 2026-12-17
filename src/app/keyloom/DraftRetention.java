package app.keyloom;

/** Rules for keeping a prepared snapshot aligned with the editable draft. */
public final class DraftRetention {
    private DraftRetention() {}

    /** A different editable draft replaces the prepared one; equal text stays prepared. */
    public static boolean preparedDraftWasReplaced(String preparedDraft, String editableDraft) {
        return preparedDraft != null && !preparedDraft.equals(editableDraft);
    }
}

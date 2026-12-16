package app.keyloom;

/** Rules for keeping the prepared snapshot aligned with the editable draft. */
public final class DraftRetention {
    private DraftRetention() {}

    /** Editing the source draft invalidates a different prepared snapshot, but not an equal one. */
    public static boolean preparedDraftWasReplaced(String preparedDraft, String editableDraft) {
        return preparedDraft != null && !preparedDraft.equals(editableDraft);
    }
}

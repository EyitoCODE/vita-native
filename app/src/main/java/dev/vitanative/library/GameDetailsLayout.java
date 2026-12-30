package dev.vitanative.library;

/** Read-only launcher layout plan; no game, storage, action or preference policy. */
record GameDetailsLayout(boolean split, int cardDp, int bodyDp, int overviewColumns,
                         int coverWidthDp, int coverHeightDp) {
    static final int GAP_DP=16, CARD_PADDING_DP=14;
    static GameDetailsLayout choose(int contentDp, int screenHeightDp, boolean landscape, float fontScale) {
        int width=Math.max(1,contentDp);
        boolean split=landscape && width>=540 && Float.isFinite(fontScale) && fontScale<=1.3f;
        int card=split?Math.min(280,Math.max(160,Math.round(width*.28f))):width;
        int body=split?width-card-GAP_DP:width;
        int columns=body>=420 && Float.isFinite(fontScale) && fontScale<=1.3f?2:1;
        int coverWidth=Math.max(1,card-2*CARD_PADDING_DP);
        // Keep artwork subordinate to the title and action on portrait/narrow windows.
        int heightLimit=landscape?Math.max(48,Math.min(208,screenHeightDp-264)):
                Math.max(48,Math.min(160,screenHeightDp-264));
        int coverHeight=Math.min(heightLimit,Math.max(1,coverWidth*5/4));
        return new GameDetailsLayout(split,card,body,columns,coverWidth,coverHeight);
    }
    static int editorPreviewDp(int heightDp) {
        return Math.max(96, Math.min(224, Math.round(Math.max(1,heightDp)*.40f)));
    }
}

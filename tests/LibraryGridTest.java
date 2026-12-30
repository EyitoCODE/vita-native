package dev.vitanative.library;

import java.util.List;
import static dev.vitanative.library.LibraryGrid.Direction;

public final class LibraryGridTest {
    public static void main(String[] args) throws java.io.IOException {
        expect(0, (int)FrameLimitPolicy.periodUs(0), "no additional cap");
        expect(25000, (int)FrameLimitPolicy.periodUs(40), "40 FPS upper cap period");
        expect(22223, (int)FrameLimitPolicy.periodUs(45), "45 FPS rounded up period");
        if (FrameLimitPolicy.nativeTiming("90") || !FrameLimitPolicy.nativeTiming("120")
                || !FrameLimitPolicy.nativeTimingRates("30,90,120").equals(java.util.Set.of("30","120")))
            throw new AssertionError("native timing cannot pretend 90 FPS is supported");
        if (!FrameLimitPolicy.compatibleCap("1", "Fixture device|Other", "Fixture device", "PCSE00240", "1.00", "PCSE00240", "1.00")
                || FrameLimitPolicy.compatibleCap("1", "Fixture device", "Other", "PCSE00240", "1.00", "PCSE00240", "1.00")
                || FrameLimitPolicy.compatibleCap("1", "Fixture device", "Fixture device", "PCSE00240", "1.00", "PCSE00240", "1.01"))
            throw new AssertionError("exact cap declaration guard");
        expect(0, DynamicResolution.target(0, 60, true), "dynamic default off");
        expect(30, DynamicResolution.target(2, 60, false), "legacy 30");
        expect(60, DynamicResolution.target(3, 60, false), "legacy 60");
        expect(0, DynamicResolution.target(4, 60, false), "legacy runtime rejects extended target");
        expect(40, DynamicResolution.target(4, 60, true), "40 FPS");
        expect(45, DynamicResolution.target(5, 60, true), "45 FPS");
        expect(90, DynamicResolution.target(6, 60, true), "90 FPS");
        expect(120, DynamicResolution.target(7, 60, true), "120 FPS");
        expect(15, DynamicResolution.target(8, 15, true), "minimum custom target");
        expect(240, DynamicResolution.target(8, 240, true), "maximum custom target");
        expect(0, DynamicResolution.target(8, 241, true), "reject invalid custom target");
        expect(2, DynamicResolution.speed(0), "default balanced speed");
        expect(0, DynamicResolution.recovery(0), "explicit zero recovery preserved");
        expect(5, DynamicResolution.recovery(61), "invalid recovery falls back");
        expect(1, RenderResolution.scale(0), "default native rendering");
        expect(5760, RenderResolution.nominal(6).width(), "6x native width");
        expect(3264, RenderResolution.nominal(6).height(), "6x native height");
        expect(2, RenderResolution.exactScale(1920, 1088), "exact supported custom dimensions");
        expect(0, RenderResolution.exactScale(480, 272), "fractional not supported by integer renderer");
        expect(0, RenderResolution.exactScale(1920, 1080), "do not confuse output resolution with internal size");
        expect(1, RenderResolution.bounds(3, 0, 0).min(), "legacy default floor");
        expect(3, RenderResolution.bounds(3, 0, 0).max(), "legacy selected ceiling");
        expect(2, RenderResolution.bounds(4, 2, 3).min(), "custom floor");
        expect(3, RenderResolution.bounds(4, 2, 3).clamp(4), "clamp initial scale to ceiling");
        expect(1, RenderResolution.bounds(2, 6, 1).min(), "malformed range safely falls back");
        if (RenderResolution.unpack(0) != null || !new RenderResolution.Size(1920,1088)
                .equals(RenderResolution.unpack((1920L << 32) | 1088L)))
            throw new AssertionError("actual packed render-buffer telemetry");
        expect(1, LibraryGrid.columns(300, 680), "narrow portrait");
        expect(2, LibraryGrid.columns(390, 844), "phone portrait");
        expect(3, LibraryGrid.columns(800, 1280), "tablet portrait");
        expect(4, LibraryGrid.columns(900, 1200), "wide tablet portrait");
        expect(0, LibraryGrid.columns(960, 420), "handheld rail");
        expect(2, LibraryGrid.columns(390, 844, 1.29f), "standard text phone");
        expect(1, LibraryGrid.columns(390, 844, 1.3f), "large text phone");
        expect(1, LibraryGrid.columns(960, 420, 2.0f), "large text handheld scrolls vertically");
        expect(0, LibraryGrid.columns(960, 420, 1.0f), "standard text keeps the landscape rail");
        expect(1, LibraryGrid.columns(900, 1200, 1.5f), "large text on a wide tablet");
        expect(LibraryGrid.STAY, LibraryGrid.selection(List.of(), "C"), "empty filter");
        expect(2, LibraryGrid.selection(List.of("A", "B", "C"), "C"), "restore visible game");
        expect(0, LibraryGrid.selection(List.of("A", "B"), "C"), "replace hidden selection");
        expect(0, LibraryGrid.selection(List.of("A"), null), "start at first visible game");
        move(1, 5, 2, Direction.UP, LibraryGrid.ADD);
        move(0, 5, 2, Direction.DOWN, 2);
        move(2, 5, 2, Direction.RIGHT, 3);
        move(2, 5, 2, Direction.LEFT, LibraryGrid.STAY);
        move(3, 5, 2, Direction.RIGHT, LibraryGrid.STAY);
        move(3, 5, 2, Direction.DOWN, 4);
        move(4, 5, 2, Direction.UP, 2);
        move(4, 5, 2, Direction.DOWN, LibraryGrid.STAY);
        move(4, 5, 2, Direction.RIGHT, LibraryGrid.STAY);
        move(0, 1, 1, Direction.DOWN, LibraryGrid.STAY);
        move(3, 5, 5, Direction.DOWN, LibraryGrid.STAY);
        move(0, 0, 2, Direction.DOWN, LibraryGrid.STAY);
        accessibilityPolicy();
        statusAccessibilityPolicy();
        oneHandedPolicy();
        readerPolicy();
        noticeDurationPolicy();
        toolbarPolicy();
        approvedShelfLayout();
        backgroundPolicy();
        animationPolicy();
        controllerPromptPolicy();
        navigationPolicy();
        libraryReturnPolicy();
        orientationPolicy();
        immersionPolicy();
        refreshPolicy();
        scalingPolicy();
        themePolicy();
        coverShapePolicy();
        titleArtworkPolicy();
        coverCropPolicy();
        artworkRolePolicy();
        artworkSearchPolicy();
        System.out.println("Library layout and controller navigation tests passed.");
    }

    private static void accessibilityPolicy() {
        var defaults = LibraryAccessibility.restore(java.util.Map.of());
        if (!defaults.equals(LibraryAccessibility.DEFAULT)) throw new AssertionError("default settings");
        expect(BrandColors.TEXT, defaults.color(BrandColors.TEXT), "default palette");
        expect(3, defaults.focusDp(3), "default tile focus border");
        expect(1, defaults.focusDp(1), "default maintenance focus border");

        var enlarged = LibraryAccessibility.restore(java.util.Map.of(
                LibraryAccessibility.CONTRAST, true, LibraryAccessibility.TEXT_SIZE, 150,
                LibraryAccessibility.MOTION, true, LibraryAccessibility.FOCUS_WIDTH, 7));
        if (!enlarged.highContrast() || !enlarged.reducedMotion()) throw new AssertionError("profile toggles");
        expect(30, Math.round(enlarged.textSp(20)), "additional text in sp");
        expect(1, LibraryPresentation.Layout.GRID.columns(960, enlarged.effectiveFontScale(1f)), "large text reflows grid");
        expect(7, enlarged.focusDp(3), "chosen focus border");
        expect(0xffffffff, enlarged.color(BrandColors.SUBTLE), "high contrast secondary text");
        expect(0xff000000, enlarged.color(BrandColors.BACKGROUND), "high contrast background");
        expect(0, enlarged.color(0), "artwork transparency preserved");
        // Invalid or stale imported values resolve to the original safe defaults.
        var invalid = LibraryAccessibility.restore(java.util.Map.of(
                LibraryAccessibility.TEXT_SIZE, "150", LibraryAccessibility.FOCUS_WIDTH, -1,
                LibraryAccessibility.MOTION, 1));
        if (!invalid.equals(defaults)) throw new AssertionError("invalid preferences");
        if (!LibraryAccessibility.restore(java.util.Map.of()).equals(defaults))
            throw new AssertionError("separate default profile");
    }

    private static void statusAccessibilityPolicy() {
        var defaults = LibraryAccessibility.restore(java.util.Map.of());
        if (defaults.colourblind() || defaults.reducedTransparency() || defaults.opaqueSurfaces())
            throw new AssertionError("default indicators and transparency unchanged");
        var colour = LibraryAccessibility.restore(java.util.Map.of(LibraryAccessibility.COLOURBLIND, true));
        if (!colour.colourblind() || colour.opaqueSurfaces() || colour.highContrast())
            throw new AssertionError("colourblind mode independent");
        var opaque = LibraryAccessibility.restore(java.util.Map.of(LibraryAccessibility.TRANSPARENCY, true));
        if (!opaque.opaqueSurfaces() || opaque.highContrast() || opaque.reducedMotion() || opaque.colourblind())
            throw new AssertionError("reduced transparency independent");
        var theme = new LibraryTheme(LibraryTheme.Mode.LIGHT, 0xff00ff00, 0xff0000ff, 80);
        expect(204, defaults.panelColor(theme, BrandColors.PANEL, false) >>> 24, "saved panel transparency");
        expect(255, opaque.panelColor(theme, BrandColors.PANEL, false) >>> 24, "opaque panel");
        expect(theme.color(BrandColors.SURFACE,false), opaque.panelColor(theme, BrandColors.SURFACE,false),
                "preserve light theme colour");
        expect(0, opaque.panelColor(theme, 0, false), "transparent idle tile remains transparent");
        var high = LibraryAccessibility.restore(java.util.Map.of(LibraryAccessibility.CONTRAST,true,
                LibraryAccessibility.TRANSPARENCY,true));
        expect(0xff101010, high.panelColor(theme, BrandColors.PANEL,false), "high contrast takes precedence");
        var background = LibraryBackground.restore(java.util.Map.of(LibraryBackground.MODE,"WALLPAPER",
                LibraryBackground.WALLPAPER,"content://local/wallpaper"));
        if (background.effectiveMode(opaque.opaqueSurfaces()) != LibraryBackground.Mode.SOLID
                || background.mode() != LibraryBackground.Mode.WALLPAPER || background.wallpaper().isEmpty())
            throw new AssertionError("temporary solid background override retains original selection");
        var prompts = LibraryControllerPrompts.restore(java.util.Map.of(LibraryControllerPrompts.OPACITY,60));
        expect(100,prompts.effectiveOpacity(opaque.opaqueSurfaces()),"opaque controller prompts");
        expect(60,prompts.effectiveOpacity(defaults.opaqueSurfaces()),"saved prompt opacity retained");
        var state = new LibraryStatus.State(LibraryStatus.Mark.READY,"Ready");
        if (!state.display(false).equals("Ready") || !state.display(true).endsWith("Ready")
                || state.display(true).equals("Ready"))
            throw new AssertionError("retain literal status and add symbol only when enabled");
        var marks = new java.util.HashSet<String>();
        for (var rating : CommunityRating.values())
            if (!marks.add(LibraryStatus.rating(rating).symbol)) throw new AssertionError("distinct compatibility marks");
        if (!LibraryAccessibility.restore(java.util.Map.of(LibraryAccessibility.COLOURBLIND,1,
                LibraryAccessibility.TRANSPARENCY,"true")).equals(defaults))
            throw new AssertionError("malformed accessibility toggles");
    }

    private static void oneHandedPolicy() {
        var off = LibraryOneHanded.restore(java.util.Map.of());
        if (off != LibraryOneHanded.OFF || off.available(390,844,false,false))
            throw new AssertionError("one-handed mode off by default");
        var left = LibraryOneHanded.restore(java.util.Map.of(LibraryOneHanded.KEY,1));
        var right = LibraryOneHanded.restore(java.util.Map.of(LibraryOneHanded.KEY,2));
        if (left != LibraryOneHanded.LEFT || right != LibraryOneHanded.RIGHT)
            throw new AssertionError("profile handedness");
        for (var side : List.of(left,right)) {
            boolean phone = side.available(390,844,false,false);
            if (!phone || !side.visible(phone,true,false) || side.visible(phone,true,true)
                    || side.visible(phone,false,false) || side.visible(false,true,false))
                throw new AssertionError("touch-only optional visibility");
            if (side.available(844,390,false,false) || side.available(800,1280,false,false)
                    || side.available(390,844,true,false) || side.available(390,844,false,true)
                    || side.available(390,440,false,false) || side.available(200,700,false,false))
                throw new AssertionError("suspend on landscape/tablet/handheld/setup/unsafe window");
            expect(106, side.reservedPadding(24,56,26),"reserve enough bottom scroll space");
        }
        if (LibraryOneHanded.restore(java.util.Map.of(LibraryOneHanded.KEY,9)) != off
                || LibraryOneHanded.restore(java.util.Map.of(LibraryOneHanded.KEY,"LEFT")) != off)
            throw new AssertionError("malformed setting falls back to off");
    }

    private static void readerPolicy() {
        var cell = LibraryReaderPolicy.cell(5,7,3);
        if (!cell.equals(new LibraryReaderPolicy.Cell(1,2,3,3)))
            throw new AssertionError("grid collection position and total rows");
        if (!LibraryReaderPolicy.cell(1,2,6).equals(new LibraryReaderPolicy.Cell(0,1,1,2)))
            throw new AssertionError("short grid without phantom cells");
        if (!LibraryReaderPolicy.cell(3,8,0).equals(new LibraryReaderPolicy.Cell(0,3,1,8)))
            throw new AssertionError("horizontal rail collection");
        if (!LibraryReaderPolicy.cell(4,8,1).equals(new LibraryReaderPolicy.Cell(4,0,8,1)))
            throw new AssertionError("compact collection");
        try { LibraryReaderPolicy.cell(8,8,3); throw new AssertionError("invalid position"); }
        catch (IllegalArgumentException expected) {}
        if (!LibraryReaderPolicy.restore(true,true,true,true,true,false,7,7))
            throw new AssertionError("unchanged same-view reader anchor");
        if (LibraryReaderPolicy.restore(false,true,true,true,true,false,7,7)
                || LibraryReaderPolicy.restore(true,false,true,true,true,false,7,7)
                || LibraryReaderPolicy.restore(true,true,false,true,true,false,7,7)
                || LibraryReaderPolicy.restore(true,true,true,false,true,false,7,7)
                || LibraryReaderPolicy.restore(true,true,true,true,false,false,7,7)
                || LibraryReaderPolicy.restore(true,true,true,true,true,true,7,7)
                || LibraryReaderPolicy.restore(true,true,true,true,true,false,7,8))
            throw new AssertionError("never steal reader focus or restore stale anchor");
    }

    private static void noticeDurationPolicy() {
        var defaults = LibraryNoticeDuration.restore(java.util.Map.of());
        if (defaults != LibraryNoticeDuration.SYSTEM || defaults.needsBanner(2000,2000))
            throw new AssertionError("normal system feedback preserved");
        for (int i=1;i<LibraryNoticeDuration.values().length;i++) {
            var mode = LibraryNoticeDuration.restore(java.util.Map.of(LibraryNoticeDuration.KEY,i));
            expect(i*10000, mode.request(2000), "user-selected minimum");
            if (!mode.needsBanner(3500,3500)) throw new AssertionError("extended feedback uses the app banner");
        }
        expect(15000, LibraryNoticeDuration.TEN.effective(3500,15000), "never shorten Android recommendation");
        expect(20000, LibraryNoticeDuration.TWENTY.effective(3500,1000), "never shorten chosen minimum");
        if (!defaults.needsBanner(2000,10000)) throw new AssertionError("system extended timeout respected");
        expect(Integer.MAX_VALUE, defaults.effective(3500,Integer.MAX_VALUE), "no timed dismiss if system requests indefinite");
        expect(5000, defaults.nativeDuration(0), "normal trophy minimum");
        expect(30000, LibraryNoticeDuration.THIRTY.nativeDuration(5000), "longer trophy popup");
        expect(60000, defaults.nativeDuration(Integer.MAX_VALUE), "bounded native overlay without dismiss control");
        if (LibraryNoticeDuration.restore(java.util.Map.of(LibraryNoticeDuration.KEY,99)) != defaults
                || LibraryNoticeDuration.restore(java.util.Map.of(LibraryNoticeDuration.KEY,"30")) != defaults)
            throw new AssertionError("invalid notice setting fallback");
    }

    private static void approvedShelfLayout() {
        var normal = LibraryScaling.DEFAULT;
        int variants = 0;
        for (int w : new int[]{320, 360, 390, 640, 800, 960, 1280}) for (int h : new int[]{260, 360, 540, 840})
            for (boolean large : new boolean[]{false, true}) for (boolean recent : new boolean[]{false, true})
                for (int count : new int[]{0, 1, 2, 4, 20}) for (var layout : LibraryPresentation.Layout.values()) {
                    int content = w - 32;
                    var home = LibraryPresentation.home(layout, w, h, content, large, recent, count, normal, 12, 4);
                    expect(content, home.gridWidth()+home.featureWidth()+home.featureGap(), "complete shelf width");
                    if (home.sideFeature() && (!recent || count == 0 || large || w <= h
                            || h < 300 || content < 540 || layout != LibraryPresentation.Layout.GRID))
                        throw new AssertionError("side feature outside eligible responsive grid");
                    if (home.sideFeature() && home.gridWidth() < 240) throw new AssertionError("cramped shelf");
                    variants++;
                }
        var handheld = LibraryPresentation.home(LibraryPresentation.Layout.GRID, 960, 540, 896, false, true, 2, normal, 12, 4);
        if (!handheld.sideFeature()) throw new AssertionError("approved wide RP6 shelf missing");
        var shortHandheld = LibraryPresentation.home(LibraryPresentation.Layout.GRID, 640, 360, 576, false, true, 2, normal, 12, 4);
        if (!shortHandheld.sideFeature()) throw new AssertionError("approved short handheld shelf missing");
        var manual = new LibraryScaling(0,0,0,6,0);
        var wanted = LibraryPresentation.home(LibraryPresentation.Layout.GRID, 960, 540, 896, false, true, 10, manual, 12, 4);
        if (wanted.sideFeature()) throw new AssertionError("manual six columns sacrificed for featured card");
        expect(2, LibraryPresentation.homeColumns(LibraryPresentation.Layout.GRID, 5, 2, normal), "small real grid");
        expect(5, LibraryPresentation.homeColumns(LibraryPresentation.Layout.GRID, 5, 2, manual), "manual order columns retained");
        expect(5, LibraryPresentation.homeColumns(LibraryPresentation.Layout.DENSE, 5, 2, normal), "dense layout stays dense");
        expect(126, LibraryPresentation.addToolWidth(640, 175, 6, 48, 7, 126, false), "approved wide labelled Add");
        expect(48, LibraryPresentation.addToolWidth(550, 175, 6, 48, 7, 126, false), "narrow icon Add");
        expect(48, LibraryPresentation.addToolWidth(960, 175, 6, 48, 7, 126, true), "stacked icon Add");
        System.out.println("approved responsive shelf: "+variants+" cases");
    }

    private static void toolbarPolicy() {
        var defaults = LibraryToolbarOptions.restore(java.util.Map.of());
        var tools = LibraryToolbarOptions.Tool.values();
        var add = LibraryToolbarOptions.Tool.ADD;
        var guide = LibraryToolbarOptions.Tool.GUIDES;
        if (!defaults.equals(LibraryToolbarOptions.defaults()) || defaults.visible().size() != 6
                || !defaults.visible().contains(add) || defaults.visible().contains(guide))
            throw new AssertionError("default toolbar");
        if (!defaults.toggle(add).equals(defaults)) throw new AssertionError("Add cannot be hidden");
        var corrupt = LibraryToolbarOptions.restore(java.util.Map.of(
                LibraryToolbarOptions.ORDER, "SETTINGS,ADD,ADD,UNKNOWN",
                LibraryToolbarOptions.HIDDEN, "ADD,SEARCH,UNKNOWN"));
        if (corrupt.order().size() != tools.length || corrupt.order().get(0) != LibraryToolbarOptions.Tool.SETTINGS
                || !corrupt.visible().contains(add) || corrupt.visible().contains(LibraryToolbarOptions.Tool.SEARCH))
            throw new AssertionError("normalized toolbar");
        var edited = defaults.move(add, tools.length - 1).toggle(guide).toggle(LibraryToolbarOptions.Tool.SETTINGS);
        if (edited.order().get(tools.length - 1) != add || !edited.visible().contains(guide)
                || edited.visible().contains(LibraryToolbarOptions.Tool.SETTINGS))
            throw new AssertionError("independent position and visibility");
        var restored = LibraryToolbarOptions.restore(java.util.Map.of(
                LibraryToolbarOptions.ORDER, edited.encodedOrder(), LibraryToolbarOptions.HIDDEN, edited.encodedHidden()));
        if (!restored.equals(edited)) throw new AssertionError("roundtrip saved profile");
        var onlyAdd = LibraryToolbarOptions.restore(java.util.Map.of(LibraryToolbarOptions.HIDDEN,
                "SEARCH,ADD,FILTER,LAYOUT,QUEUE,SETTINGS,GUIDES"));
        if (!onlyAdd.visible().equals(List.of(add))) throw new AssertionError("required Add remains visible");
        if (!LibraryToolbarOptions.restore(java.util.Map.of()).equals(defaults))
            throw new AssertionError("other profile remains unchanged");
        expect(6, LibraryToolbarOptions.columns(296, 48, 6, 7), "320dp phone toolbar wraps");
        expect(3, LibraryToolbarOptions.columns(166, 48, 6, 8), "narrow window wraps all tools");
        expect(7, LibraryToolbarOptions.columns(648, 48, 6, 7), "wide toolbar");
        expect(2, LibraryToolbarOptions.columns(296, 48, 6, 2), "Add plus overflow only");
        expect(6, LibraryToolbarOptions.verticalNeighbor(0, 7, 6, true), "first row to overflow");
        expect(6, LibraryToolbarOptions.verticalNeighbor(5, 7, 6, true), "partial row focus clamp");
        expect(0, LibraryToolbarOptions.verticalNeighbor(6, 7, 6, false), "controller returns to first row");
        expect(-1, LibraryToolbarOptions.verticalNeighbor(6, 7, 6, true), "bottom row moves to game list");
    }

    private static void scalingPolicy() {
        var auto = LibraryScaling.restore(java.util.Map.of());
        if (!auto.equals(LibraryScaling.DEFAULT)) throw new AssertionError("automatic profile");
        expect(12, auto.margin(390, 12), "default phone margins");
        expect(48, auto.toolbar(366), "default toolbar");
        expect(8, auto.gap(390), "default compact gap");
        expect(2, auto.columns(LibraryPresentation.Layout.GRID, 390, 366, 8, 4, 1f), "default phone grid");
        expect(5, auto.columns(LibraryPresentation.Layout.GRID, 960, 896, 12, 4, 1f), "default wide grid");
        var custom = LibraryScaling.restore(java.util.Map.of(LibraryScaling.INTERFACE, 130,
                LibraryScaling.TOOLBAR, 72, LibraryScaling.SPACING, 24, LibraryScaling.COLUMNS, 6, LibraryScaling.MARGIN, 48));
        expect(72, custom.toolbar(224), "large toolbar when space allows");
        expect(48, custom.toolbar(52), "narrow toolbar preserves touch floor");
        expect(24, custom.gap(320), "manual cover gaps");
        expect(24, custom.rowGap(320), "manual row gaps");
        expect(16, custom.margin(160, 12), "margin clamp retains 128dp content");
        expect(1, custom.columns(LibraryPresentation.Layout.GRID, 280, 184, 24, 5, 1f), "manual six clamped on narrow phone");
        expect(6, custom.columns(LibraryPresentation.Layout.GRID, 1280, 1184, 24, 5, 1f), "six columns on wide tablet");
        expect(1, custom.columns(LibraryPresentation.Layout.GRID, 1280, 1184, 24, 5, 1.5f), "large text overrides columns");
        expect(0, custom.columns(LibraryPresentation.Layout.CAROUSEL, 390, 294, 24, 5, 1f), "carousel remains horizontal");
        expect(1, custom.columns(LibraryPresentation.Layout.COMPACT, 1280, 1184, 24, 8, 1f), "compact remains one column");
        expect(184, custom.railWidth(190, 184), "rail never exceeds usable display");
        var invalid = LibraryScaling.restore(java.util.Map.of(LibraryScaling.INTERFACE, -1,
                LibraryScaling.TOOLBAR, 12, LibraryScaling.SPACING, 100, LibraryScaling.COLUMNS, 99,
                LibraryScaling.MARGIN, "bad"));
        if (!invalid.equals(auto)) throw new AssertionError("invalid preference normalization");
        var text = LibraryAccessibility.restore(java.util.Map.of(LibraryAccessibility.TEXT_SIZE, 115));
        expect(23, Math.round(text.textSp(20)), "independent moderate text setting");
        if (!LibraryScaling.restore(java.util.Map.of()).equals(auto))
            throw new AssertionError("separate profiles");
    }

    private static void refreshPolicy() {
        var none = java.util.List.<String>of();
        if (!LibraryRefreshPolicy.changed(null, "first", false, false, none, none, false)
                || LibraryRefreshPolicy.changed("same", "same", false, false, none, none, true)
                || !LibraryRefreshPolicy.changed("old", "new", false, false, none, none, true))
            throw new AssertionError("first/changed scan redraw, equivalent scan does not");
        if (!LibraryRefreshPolicy.changed("first", null, false, true, none, none, true)
                || LibraryRefreshPolicy.changed("first", null, true, true, none, none, true)
                || !LibraryRefreshPolicy.changed("first", "first", true, false, none, none, true))
            throw new AssertionError("new failure, unchanged failure and recovered scan");
        if (!LibraryRefreshPolicy.changed("same", "same", false, false, none, java.util.List.of("new job"), true))
            throw new AssertionError("queue transition changes visible library state");
        if (LibraryRefreshPolicy.pull(0, 2, 8) || LibraryRefreshPolicy.pull(80, 20, 8)
                || LibraryRefreshPolicy.pull(2, -80, 8) || !LibraryRefreshPolicy.pull(8, 80, 8))
            throw new AssertionError("only deliberate downward vertical pull qualifies");
        if (LibraryRefreshPolicy.POLL_MS < 30_000 || LibraryRefreshPolicy.DEBOUNCE_MS <= 0)
            throw new AssertionError("bounded monitoring policy");
    }

    private static void immersionPolicy() {
        if (!LibraryImmersion.requested(false, true) || LibraryImmersion.requested(true, true)
                || LibraryImmersion.requested(false, false))
            throw new AssertionError("fullscreen only while browsing and game details, not setup or settings");
        if (LibraryImmersion.command(null, true, false) != LibraryImmersion.Command.HIDE
                || LibraryImmersion.command(null, false, false) != LibraryImmersion.Command.SHOW
                || LibraryImmersion.command(false, true, false) != LibraryImmersion.Command.HIDE
                || LibraryImmersion.command(true, false, false) != LibraryImmersion.Command.SHOW)
            throw new AssertionError("initial configuration and mode transitions");
        if (LibraryImmersion.command(true, true, false) != LibraryImmersion.Command.KEEP
                || LibraryImmersion.command(false, false, false) != LibraryImmersion.Command.KEEP)
            throw new AssertionError("ordinary catalog redrawing does not dismiss transient system bars");
        if (LibraryImmersion.command(true, true, true) != LibraryImmersion.Command.HIDE
                || LibraryImmersion.command(false, false, true) != LibraryImmersion.Command.KEEP)
            throw new AssertionError("restore browsing immersion on actual foreground/focus return only");
    }

    private static void orientationPolicy() {
        var empty = java.util.Map.<String, Object>of();
        if (OrientationPolicy.library(empty, true) != OrientationPolicy.Mode.LANDSCAPE
                || OrientationPolicy.library(empty, false) != OrientationPolicy.Mode.AUTOMATIC
                || OrientationPolicy.gameplay(empty, "PCSE00240") != OrientationPolicy.Mode.LANDSCAPE)
            throw new AssertionError("device and gameplay defaults");
        if (!OrientationPolicy.handheld("Retroid", "retroid", "RP6", false)
                || !OrientationPolicy.handheld("unknown", "unknown", "unknown", true)
                || OrientationPolicy.handheld("Google", "google", "Pixel", false)
                || OrientationPolicy.handheld(null, null, null, false))
            throw new AssertionError("integrated handheld evidence, not an external controller");
        var profile = java.util.Map.of(OrientationPolicy.LIBRARY, "PORTRAIT", OrientationPolicy.GAMEPLAY, "REVERSE_LANDSCAPE",
                "game.PCSE00240." + OrientationPolicy.GAMEPLAY, "AUTOMATIC");
        if (OrientationPolicy.library(profile, true) != OrientationPolicy.Mode.PORTRAIT
                || OrientationPolicy.gameplay(profile, null) != OrientationPolicy.Mode.REVERSE_LANDSCAPE
                || OrientationPolicy.gameplay(profile, "PCSE00240") != OrientationPolicy.Mode.AUTOMATIC
                || OrientationPolicy.gameplay(profile, "PCSF00024") != OrientationPolicy.Mode.REVERSE_LANDSCAPE)
            throw new AssertionError("launcher, profile gameplay, per-title override and inherited mode");
        var malformed = java.util.Map.of(OrientationPolicy.LIBRARY, 3, OrientationPolicy.GAMEPLAY, "future",
                "game.PCSE00240." + OrientationPolicy.GAMEPLAY, "invalid");
        if (OrientationPolicy.library(malformed, true) != OrientationPolicy.Mode.LANDSCAPE
                || OrientationPolicy.gameplay(malformed, "PCSE00240") != OrientationPolicy.Mode.LANDSCAPE)
            throw new AssertionError("invalid imported preferences fallback");
        if (OrientationPolicy.gameplay(empty, "PCSE00240") != OrientationPolicy.Mode.LANDSCAPE)
            throw new AssertionError("other profile remains separate");
    }

    private static void libraryReturnPolicy() {
        var position = new LibraryReturn.Position("default", "PCSE00240", "1.00", "GRID:400",
                45, 270, true, 1, "ALL", "test");
        var pending = LibraryReturn.Pending.create(position, true);
        if (!pending.matches("default", "PCSE00240", pending.token(), "default")
                || pending.matches("second", "PCSE00240", pending.token(), "default")
                || pending.matches("default", "PCSE00240", pending.token(), "second")
                || pending.matches("default", "PCSE00001", pending.token(), "default")
                || pending.matches("default", "PCSE00240", null, "default")
                || pending.matches("default", "PCSE00240", LibraryReturn.Pending.create(position, true).token(), "default"))
            throw new AssertionError("exact profile, title and transient token");
        var standalone = LibraryReturn.Pending.create(position, false);
        if (standalone.matches("default", "PCSE00240", standalone.token(), "default"))
            throw new AssertionError("standalone is not a hosted return");
        var next = position.forTitle("PCSF00024", "1.01");
        if (!next.title().equals("PCSF00024") || !next.version().equals("1.01")
                || next.x() != 45 || next.y() != 270 || !next.search().equals("test"))
            throw new AssertionError("preserve viewport when Continue selects a different title");
        var invalidOffsets = new LibraryReturn.Position("default", "PCSE00240", "1.00",
                "GRID:400", -10, -1, false, 0, null, null);
        if (invalidOffsets.x() != 0 || invalidOffsets.y() != 0 || !invalidOffsets.region().equals("ALL"))
            throw new AssertionError("invalid placement offsets clamp safely");
    }

    private static void navigationPolicy() {
        var normal = LibraryNavigation.defaults();
        var pad = normal.rebind(LibraryNavigation.Action.QUICK_ACTIONS, LibraryNavigation.Button.DPAD_LEFT);
        if (pad == null || pad.action(LibraryNavigation.Button.Y) != LibraryNavigation.Action.LEFT
                || pad.action(LibraryNavigation.Button.DPAD_LEFT) != LibraryNavigation.Action.QUICK_ACTIONS
                || pad.rebind(LibraryNavigation.Action.RIGHT, LibraryNavigation.Button.NONE) != null
                || !pad.equals(LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.KEY, pad.encoded()))))
            throw new AssertionError("Directional swap or safe round trip");
        var old = normal.rebind(LibraryNavigation.Action.SEARCH, LibraryNavigation.Button.START);
        String legacy = old.encoded().split(",UP=")[0];
        if (!old.equals(LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.KEY, legacy))))
            throw new AssertionError("Existing shortcut bindings lost during migration");

        if (!normal.equals(LibraryNavigation.restore(java.util.Map.of()))
                || normal.button(LibraryNavigation.Action.PAGE_NEXT) != LibraryNavigation.Button.R1)
            throw new AssertionError("default page shoulders");
        var swap = normal.rebind(LibraryNavigation.Action.SEARCH, LibraryNavigation.Button.Y);
        if (swap == null || swap.button(LibraryNavigation.Action.SEARCH) != LibraryNavigation.Button.Y
                || swap.button(LibraryNavigation.Action.QUICK_ACTIONS) != LibraryNavigation.Button.X)
            throw new AssertionError("collision swaps assignments");
        if (normal.rebind(LibraryNavigation.Action.CONFIRM, LibraryNavigation.Button.NONE) != null)
            throw new AssertionError("mandatory confirm cannot be unassigned");
        var withoutSearch = normal.rebind(LibraryNavigation.Action.SEARCH, LibraryNavigation.Button.NONE);
        if (withoutSearch == null || withoutSearch.rebind(LibraryNavigation.Action.SEARCH, LibraryNavigation.Button.A) != null)
            throw new AssertionError("unassigned optional action cannot evict mandatory confirm");
        if (!swap.equals(LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.KEY, swap.encoded()))))
            throw new AssertionError("binding roundtrip");
        if (!normal.equals(LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.KEY, "CONFIRM=NONE,BACK=B"))))
            throw new AssertionError("invalid/incomplete bindings fall back safely");
        var migrated = LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.LEGACY_SHOULDERS, 0));
        if (migrated.button(LibraryNavigation.Action.FILTER_NEXT) != LibraryNavigation.Button.R1
                || migrated.button(LibraryNavigation.Action.PAGE_NEXT) != LibraryNavigation.Button.R2)
            throw new AssertionError("explicit legacy shoulder filter preference preserved");
        var legacyOff = LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.LEGACY_SHOULDERS, 1));
        if (legacyOff.action(LibraryNavigation.Button.L1) != null
                || legacyOff.action(LibraryNavigation.Button.R1) != null)
            throw new AssertionError("legacy off remains unassigned");
        if (LibraryNavigation.restore(java.util.Map.of(LibraryNavigation.SPEED, 2)).speed() != LibraryNavigation.Speed.FAST
                || LibraryNavigation.Speed.FAST.repeatMs >= LibraryNavigation.Speed.SLOW.repeatMs)
            throw new AssertionError("repeat speed");
        if (LibraryNavigation.stick(0.4f, 0, null) != null
                || LibraryNavigation.stick(0.8f, 0.1f, null) != Direction.RIGHT
                || LibraryNavigation.stick(0.4f, 0, Direction.RIGHT) != Direction.RIGHT
                || LibraryNavigation.stick(-0.4f, 0, Direction.RIGHT) != null
                || LibraryNavigation.stick(0, 0.8f, Direction.RIGHT) != Direction.DOWN
                || LibraryNavigation.stick(0, 0, Direction.DOWN) != null)
            throw new AssertionError("stick direction and hysteresis");
        expect(8, LibraryNavigation.pageTarget(2, 20, 3, 400, 190, true), "portrait page by rows");
        expect(5, LibraryNavigation.pageTarget(2, 20, 0, 600, 190, true), "rail page");
        expect(19, LibraryNavigation.pageTarget(18, 20, 3, 400, 190, true), "clamp end");
        expect(0, LibraryNavigation.pageTarget(2, 20, 3, 400, 190, false), "clamp start");
        expect(-1, LibraryNavigation.pageTarget(0, 0, 3, 400, 190, true), "empty catalog");
        expect(3, LibraryNavigation.pageTarget(0, 20, 3, 400, 0, true), "not laid out fallback");
        if (!LibraryControllerPrompts.Family.PLAYSTATION.label(LibraryNavigation.Button.X).equals("\u25a1")
                || !LibraryControllerPrompts.Family.NINTENDO.label(LibraryNavigation.Button.Y).equals("X")
                || !LibraryControllerPrompts.Family.XBOX.label(LibraryNavigation.Button.R1).equals("RB"))
            throw new AssertionError("dynamic positional glyphs");
    }

    private static void controllerPromptPolicy() {
        var normal = LibraryControllerPrompts.restore(java.util.Map.of());
        if (!normal.equals(LibraryControllerPrompts.DEFAULT) || normal.visible(false, true)
                || normal.visible(true, false) || !normal.visible(true, true))
            throw new AssertionError("automatic requires controller and controller input");
        if(normal.family()!=LibraryControllerPrompts.Family.AUTO
                ||normal.familyFor(LibraryControllerPrompts.Family.XBOX)!=LibraryControllerPrompts.Family.XBOX
                ||normal.familyFor(null)!=LibraryControllerPrompts.Family.GENERIC)
            throw new AssertionError("automatic detected controller family");
        var always = LibraryControllerPrompts.restore(java.util.Map.of(LibraryControllerPrompts.MODE, 1,
                LibraryControllerPrompts.FAMILY, 2, LibraryControllerPrompts.SIZE, 125, LibraryControllerPrompts.OPACITY, 60));
        if (!always.visible(false, false) || !always.visible(true, true)
                || always.familyFor(LibraryControllerPrompts.Family.XBOX) != LibraryControllerPrompts.Family.NINTENDO
                || always.family() != LibraryControllerPrompts.Family.NINTENDO
                || !always.family().confirm.equals("B") || !always.family().back.equals("A")
                || !always.family().actions.equals("X") || always.sizePercent() != 125
                || always.effectiveOpacity(false) != 60 || always.effectiveOpacity(true) != 100)
            throw new AssertionError("always visible, styling, contrast override");
        var hidden = LibraryControllerPrompts.restore(java.util.Map.of(LibraryControllerPrompts.MODE, 2,
                LibraryControllerPrompts.FAMILY, 1));
        if (hidden.visible(true, true) || hidden.visible(false, false)
                || !hidden.family().actions.equals("Y") || !hidden.family().shoulders.equals("LB/RB"))
            throw new AssertionError("hidden mode and Xbox labels");
        if (!LibraryControllerPrompts.restore(java.util.Map.of(LibraryControllerPrompts.MODE, -3,
                LibraryControllerPrompts.FAMILY, 99, LibraryControllerPrompts.SIZE, 0,
                LibraryControllerPrompts.OPACITY, "invalid")).equals(normal)
                || !LibraryControllerPrompts.restore(java.util.Map.of()).equals(normal))
            throw new AssertionError("invalid saved settings and independent default profile");
    }

    private static void animationPolicy() {
        var defaults = LibraryAnimations.restore(java.util.Map.of());
        if (!defaults.equals(LibraryAnimations.DEFAULT) || defaults.speed() != LibraryAnimations.Speed.NORMAL)
            throw new AssertionError("motion defaults");
        for (var effect : LibraryAnimations.Effect.values()) {
            if (!defaults.enabled(effect, false, true) || defaults.enabled(effect, true, true)
                    || defaults.enabled(effect, false, false))
                throw new AssertionError("default animation and both override sources");
        }
        var edited = LibraryAnimations.restore(java.util.Map.of(
                LibraryAnimations.MENU, false, LibraryAnimations.SPEED, 2));
        if (!edited.enabled(LibraryAnimations.Effect.SCROLL, false, true)
                || edited.enabled(LibraryAnimations.Effect.MENU, false, true)
                || !edited.enabled(LibraryAnimations.Effect.LAUNCH, false, true)
                || edited.speed() != LibraryAnimations.Speed.FAST)
            throw new AssertionError("independent settings");
        var disabled = LibraryAnimations.restore(java.util.Map.of(
                LibraryAnimations.MASTER, false, LibraryAnimations.MENU, false, LibraryAnimations.SPEED, 0));
        for (var effect : LibraryAnimations.Effect.values())
            if (disabled.enabled(effect, false, true)) throw new AssertionError("master off");
        if (disabled.menu() || !disabled.launch() || disabled.speed() != LibraryAnimations.Speed.SLOW)
            throw new AssertionError("master override preserves choices");
        if (!(LibraryAnimations.Speed.FAST.menuMs < LibraryAnimations.Speed.NORMAL.menuMs
                && LibraryAnimations.Speed.NORMAL.menuMs < LibraryAnimations.Speed.SLOW.menuMs
                && LibraryAnimations.Speed.FAST.scrollMs < LibraryAnimations.Speed.NORMAL.scrollMs
                && LibraryAnimations.Speed.NORMAL.scrollMs < LibraryAnimations.Speed.SLOW.scrollMs))
            throw new AssertionError("ordered speeds");
        if (!LibraryAnimations.restore(java.util.Map.of(LibraryAnimations.SPEED, -1,
                LibraryAnimations.SCROLL, "invalid")).equals(defaults))
            throw new AssertionError("invalid stored preference fallback");
        if (!LibraryAnimations.restore(java.util.Map.of()).equals(defaults))
            throw new AssertionError("another profile remains at defaults");
    }

    private static void artworkSearchPolicy() throws java.io.IOException {
        String title = "Fixture & q=other # title";
        for (ArtworkRole role : ArtworkRole.values()) {
            String query = ArtworkSearch.query(title, "PCSE01234", role);
            var url = java.net.URI.create(ArtworkSearch.url(title, "PCSE01234", role));
            if (!"https".equals(url.getScheme()) || !"www.google.com".equals(url.getHost())
                    || !"/search".equals(url.getPath()) || url.getFragment() != null || url.getUserInfo() != null)
                throw new AssertionError("fixed HTTPS search destination");
            String rawQuery = url.getRawQuery();
            if (!rawQuery.startsWith("tbm=isch&q=") || rawQuery.split("&",-1).length!=2)
                throw new AssertionError("title must not inject extra parameters");
            String decoded = java.net.URLDecoder.decode(rawQuery.substring("tbm=isch&q=".length()),
                    java.nio.charset.StandardCharsets.UTF_8.name());
            if (!decoded.equals(query) || !decoded.contains("PCSE01234") || !decoded.contains("PlayStation Vita North America"))
                throw new AssertionError("encoded exact game identity");
            String term = switch (role) {
                case COVER -> "cover artwork";
                case ICON -> "game icon";
                case BACKGROUND -> "background artwork";
            };
            if (!decoded.endsWith(term)) throw new AssertionError("role-specific search");
        }
        if (!ArtworkSearch.query("Fixture", "PCSB01234", ArtworkRole.COVER).contains("PlayStation Vita Europe")
                || !ArtworkSearch.query("Fixture", "PCSC01234", ArtworkRole.COVER).contains("PlayStation Vita Japan")
                || !ArtworkSearch.query("Fixture", "PCSD01234", ArtworkRole.COVER).contains("PlayStation Vita Asia")
                || !ArtworkSearch.query("", "PCSI01234", ArtworkRole.COVER).equals("PCSI01234 PlayStation Vita cover artwork"))
            throw new AssertionError("exact title region; unknown does not guess");
        try {
            ArtworkSearch.url("Fixture", "not-a-title", ArtworkRole.COVER);
            throw new AssertionError("invalid title search");
        } catch (IllegalArgumentException expected) {}
    }

    private static void artworkRolePolicy() {
        if (ArtworkRole.restore(null) != ArtworkRole.COVER
                || ArtworkRole.restore("future") != null
                || !ArtworkRole.COVER.directory.equals("custom-covers"))
            throw new AssertionError("existing cover location and historical picker migration");
        var slots = new java.util.HashSet<String>();
        for (var role : ArtworkRole.values()) {
            if (ArtworkRole.restore(role.name()) != role || !slots.add(role.directory))
                throw new AssertionError("artwork role must have a distinct stable slot");
        }
        if (ArtworkRole.ICON.defaultAspect != CoverCrop.Aspect.SQUARE
                || ArtworkRole.BACKGROUND.defaultAspect != CoverCrop.Aspect.LANDSCAPE
                || ArtworkRole.COVER.defaultAspect != CoverCrop.Aspect.ORIGINAL)
            throw new AssertionError("role-specific edit defaults");
    }

    private static void coverCropPolicy() {
        var original = CoverCrop.DEFAULT.plan(1024,768);
        expect(512, original.outputWidth(), "original cover output width");
        expect(384, original.outputHeight(), "original cover output height");
        var rotated = CoverCrop.DEFAULT.rotate().plan(1024,768);
        expect(384, rotated.outputWidth(), "rotated cover width");
        expect(512, rotated.outputHeight(), "rotated cover height");
        var square = new CoverCrop(CoverCrop.Aspect.SQUARE,0,200,50,50).plan(1000,600);
        expect(350, Math.round(square.left()), "centered horizontal zoom crop");
        expect(150, Math.round(square.top()), "centered vertical zoom crop");
        expect(300, Math.round(square.width()), "square zoom width");
        expect(512, square.outputWidth(), "bounded output resolution");
        var edge = new CoverCrop(CoverCrop.Aspect.SQUARE,0,200,100,100).plan(1000,600);
        expect(700, Math.round(edge.left()), "right aligned crop");
        expect(300, Math.round(edge.top()), "bottom aligned crop");
        var malformed = new CoverCrop(null,-1,500,-20,140);
        if (malformed.turns()!=3 || malformed.zoom()!=300 || malformed.horizontal()!=0
                || malformed.vertical()!=100 || malformed.aspect()!=CoverCrop.Aspect.ORIGINAL)
            throw new AssertionError("bounded crop preferences");
        for (var aspect : CoverCrop.Aspect.values()) for (int turns=0; turns<4; turns++)
            for (int[] dimensions : new int[][]{{1024,768},{600,1000},{1,100},{100,1},{1,1}})
                for (int zoom : new int[]{100,200,300}) for (int position : new int[]{0,50,100}) {
                    var crop = new CoverCrop(aspect,turns,zoom,position,position).plan(dimensions[0],dimensions[1]);
                    int w=turns%2==0 ? dimensions[0]:dimensions[1], h=turns%2==0 ? dimensions[1]:dimensions[0];
                    if (crop.left() < -.001 || crop.top() < -.001 || crop.width() <= 0 || crop.height() <= 0
                            || crop.left()+crop.width()>w+.001 || crop.top()+crop.height()>h+.001
                            || crop.outputWidth()<1 || crop.outputHeight()<1
                            || crop.outputWidth()>512 || crop.outputHeight()>512)
                        throw new AssertionError("crop must fit rotated source and bounded output");
                }
    }

    private static void titleArtworkPolicy() {
        var first = TitleArtworkSpec.from("Fixture Adventure", "PCSE01234");
        if (!first.equals(TitleArtworkSpec.from("Fixture Adventure", "PCSE01234")))
            throw new AssertionError("stable artwork identity");
        if (first.equals(TitleArtworkSpec.from("Fixture Adventure", "PCSE04321")))
            throw new AssertionError("different regional title identity");
        if (!TitleArtworkSpec.from("  Fixture\n\u202e Adventure  ", "PCSE01234").title().equals("Fixture Adventure"))
            throw new AssertionError("strip controls and normalize spaces");
        if (!TitleArtworkSpec.from("", "PCSE01234").title().equals("PCSE01234"))
            throw new AssertionError("known ID when title unavailable");
        var longTitle = TitleArtworkSpec.from("\ud83d\ude80".repeat(200), "PCSE01234");
        expect(100, longTitle.title().codePointCount(0, longTitle.title().length()), "bounded Unicode title");
        if (first.palette() < 0 || first.palette() >= 6 || first.motif() < 0 || first.motif() >= 5)
            throw new AssertionError("valid deterministic geometry");
    }

    private static void coverShapePolicy() {
        if (LibraryCoverShape.restore(null) != LibraryCoverShape.SLIGHT
                || LibraryCoverShape.restore("future") != LibraryCoverShape.SLIGHT
                || LibraryCoverShape.restore(1) != LibraryCoverShape.SLIGHT)
            throw new AssertionError("default slightly rounded rectangle");
        for (var mode : LibraryCoverShape.values()) {
            if (LibraryCoverShape.restore(mode.name()) != mode) throw new AssertionError("shape round trip");
            for (int[] bounds : new int[][]{{54,54},{160,232},{232,148},{72,96},{1,1},{1,88},{0,0}}) {
                var size = mode.fit(bounds[0], bounds[1]);
                if (size.width() < 1 || size.height() < 1 || size.width() > Math.max(1,bounds[0])
                        || size.height() > Math.max(1,bounds[1])) throw new AssertionError("shape bounds");
                if (mode.squareFootprint() && size.width() != size.height()) throw new AssertionError("square footprint");
                float radius = mode.corner(size.width(),size.height());
                if (radius < 0 || radius > Math.min(size.width(),size.height()) / 2f)
                    throw new AssertionError("shape radius");
            }
        }
        var rectangle = LibraryCoverShape.SLIGHT.fit(120,120);
        expect(96, rectangle.width(), "slightly rounded portrait rectangle width");
        expect(120, rectangle.height(), "slightly rounded portrait rectangle height");
        var bubble = LibraryCoverShape.BUBBLE.fit(120,120);
        expect(120, bubble.width(), "bubble edge");
        expect(60, Math.round(LibraryCoverShape.BUBBLE.corner(bubble.width(),bubble.height())), "bubble radius");
        if (LibraryCoverShape.SHARP.corner(96,120) != 0 || LibraryCoverShape.SQUARE.corner(120,120) != 0
                || LibraryCoverShape.ROUNDED.corner(96,120) <= LibraryCoverShape.SLIGHT.corner(96,120))
            throw new AssertionError("distinct corners");
    }

    private static void themePolicy() {
        var defaults = LibraryTheme.restore(java.util.Map.of());
        if (!defaults.equals(LibraryTheme.DEFAULT) || defaults.effective(false) != LibraryTheme.Mode.DARK)
            throw new AssertionError("dark mint default");
        expect(0xff6af2cf, defaults.accent(), "mint raw default");
        expect(0xff080f1e, defaults.color(BrandColors.BACKGROUND, false), "approved base");
        expect(0xff1c3844, defaults.color(BrandColors.ACCENT, false), "muted selected fill");
        expect(0xff6af2cf, defaults.primaryFill(false), "mint primary fill");
        expect(0xff080f1e, defaults.primaryText(false), "dark on-primary text");
        var legacy = LibraryTheme.restore(java.util.Map.of(LibraryTheme.ACCENT, BrandColors.ACCENT,
                LibraryTheme.TINT, BrandColors.BACKGROUND));
        expect(BrandColors.ACCENT, legacy.accent(), "explicit old blue preserved");
        expect(BrandColors.BACKGROUND, legacy.tint(), "explicit old navy tint preserved");
        if (!LibraryTheme.importCode("VITA-NATIVE-THEME/1;DARK;#23548D;#0A193B;100").equals(legacy)
                || !LibraryTheme.importCode(legacy.exportCode()).equals(legacy))
            throw new AssertionError("legacy V1 round trip");
        expect(defaults.color(BrandColors.BACKGROUND, false),
                defaults.background(BrandColors.BACKGROUND, false), "historical navy background sentinel");
        var roles = java.util.List.of(BrandColors.BACKGROUND, BrandColors.DEEP, BrandColors.PANEL,
                BrandColors.SURFACE, BrandColors.OUTLINE, BrandColors.ACCENT, BrandColors.ACTIVE,
                BrandColors.HIGHLIGHT, BrandColors.TEXT, BrandColors.SUBTLE, BrandColors.PRIMARY,
                BrandColors.ON_PRIMARY, BrandColors.CONTROL_OUTLINE);
        if (new java.util.HashSet<>(roles).size() != roles.size()) throw new AssertionError("semantic role collision");
        var system = new LibraryTheme(LibraryTheme.Mode.SYSTEM, 0xffff0000, 0xff00ff00, 80);
        if (system.effective(true) != LibraryTheme.Mode.DARK || system.effective(false) != LibraryTheme.Mode.LIGHT)
            throw new AssertionError("system match");
        var black = new LibraryTheme(LibraryTheme.Mode.AMOLED, 0xffffffff, 0xffffffff, 90);
        expect(0xff000000, black.color(BrandColors.BACKGROUND, false), "AMOLED black base");
        expect(204, system.panel(BrandColors.PANEL, false) >>> 24, "panel opacity");
        expect(255, system.panel(BrandColors.TEXT, false) >>> 24, "text always opaque");
        if (!LibraryTheme.importCode(system.exportCode()).equals(system)
                || !LibraryTheme.importCode(defaults.exportCode()).equals(defaults))
            throw new AssertionError("portable theme code round trip");
        for (String invalid : new String[]{"VITA-NATIVE-THEME/2;DARK;#FFFFFF;#000000;80",
                "VITA-NATIVE-THEME/1;DARK;#FFFFFF;#000000;0",
                "VITA-NATIVE-THEME/1;DARK;file:///private;#000000;100",
                defaults.exportCode() + ";profile=private"}) {
            try { LibraryTheme.importCode(invalid); throw new AssertionError("invalid code accepted"); }
            catch (IllegalArgumentException expected) { }
        }
        if (!LibraryTheme.restore(java.util.Map.of(LibraryTheme.MODE, "future", LibraryTheme.ACCENT, 1,
                LibraryTheme.TINT, "bad", LibraryTheme.OPACITY, 3)).equals(defaults))
            throw new AssertionError("malformed preferences");
        // Extremal colours exercise the semantic light/dark contrast clamps for main surfaces.
        for (var mode : LibraryTheme.Mode.values()) for (int rgb : new int[]{0xff000000, 0xffffffff, 0xffff0000, 0xff00ff00}) {
            var theme = new LibraryTheme(mode, rgb, rgb, 80);
            for (boolean night : new boolean[]{false, true})
                for (int surface : new int[]{BrandColors.BACKGROUND, BrandColors.PANEL, BrandColors.SURFACE,
                        BrandColors.ACCENT, BrandColors.ACTIVE}) {
                    int bg = theme.color(surface, night);
                    if (contrast(bg, theme.color(BrandColors.TEXT, night)) < 4.5
                            || contrast(bg, theme.color(BrandColors.SUBTLE, night)) < 4.5)
                        throw new AssertionError("theme contrast " + mode + " " + Integer.toHexString(bg));
                }
        }
        // WCAG independent oracle across swatches, arbitrary RGB extremes,
        // every palette mode, actual opacity composites, and accessibility override.
        var colours = new java.util.ArrayList<Integer>(java.util.List.of(0xff000000, 0xffffffff,
                0xffff0000, 0xff00ff00, 0xff0000ff, 0xffffff00, 0xffff00ff, 0xff00ffff,
                0xff123456, 0xfff0e1d2));
        for (var swatch : LibraryTheme.swatches(true)) colours.add(swatch.rgb());
        for (var swatch : LibraryTheme.swatches(false)) colours.add(swatch.rgb());
        for (var mode : LibraryTheme.Mode.values()) for (int a : colours) for (int tint : colours)
            for (int opacity : new int[]{80,90,100}) for (boolean night : new boolean[]{false,true}) {
                var theme = new LibraryTheme(mode, a, tint, opacity);
                var faces = new java.util.ArrayList<Integer>();
                for (int role : new int[]{BrandColors.BACKGROUND, BrandColors.DEEP, BrandColors.PANEL,
                        BrandColors.SURFACE, BrandColors.ACCENT, BrandColors.ACTIVE})
                    faces.add(theme.color(role, night));
                for (int role : new int[]{BrandColors.PANEL, BrandColors.SURFACE})
                    for (int backdrop : new int[]{0xff000000, 0xffffffff})
                        faces.add(LibraryTheme.composite(theme.panel(role, night), backdrop));
                for (var tone : LibraryBackground.Tone.values())
                    faces.add(theme.background(tone.color, night));
                for (int face : faces) {
                    for (int role : new int[]{BrandColors.TEXT, BrandColors.SUBTLE, BrandColors.HIGHLIGHT})
                        if (contrast(face, theme.color(role, night)) < 4.5)
                            throw new AssertionError("WCAG text/focus contrast " + theme.exportCode());
                    for (int role : new int[]{BrandColors.PRIMARY, BrandColors.CONTROL_OUTLINE})
                        if (contrast(face, theme.color(role, night)) < 3.0)
                            throw new AssertionError("WCAG control boundary " + theme.exportCode());
                }
                if (contrast(theme.primaryFill(night), theme.primaryText(night)) < 4.5)
                    throw new AssertionError("WCAG on-primary");
            }
        var high = LibraryAccessibility.restore(java.util.Map.of(LibraryAccessibility.CONTRAST, true,
                LibraryAccessibility.TRANSPARENCY, true));
        if (contrast(high.color(BrandColors.PRIMARY), high.color(BrandColors.ON_PRIMARY)) < 4.5
                || high.panelColor(defaults, BrandColors.PANEL, true) >>> 24 != 255)
            throw new AssertionError("high contrast primary/opaque");
        for (int role : new int[]{BrandColors.BACKGROUND, BrandColors.DEEP, BrandColors.PANEL,
                BrandColors.SURFACE, BrandColors.ACCENT, BrandColors.ACTIVE}) {
            for (int fg : new int[]{BrandColors.TEXT, BrandColors.SUBTLE, BrandColors.HIGHLIGHT})
                if (contrast(high.color(role), high.color(fg)) < 4.5)
                    throw new AssertionError("high contrast foreground");
            if (contrast(high.color(role), high.color(BrandColors.CONTROL_OUTLINE)) < 3.0)
                throw new AssertionError("high contrast control outline");
        }
        if (system.imageShade(178, false) < 224 || system.imageShade(178, true) != 178)
            throw new AssertionError("light wallpaper contrast wash");
    }

    private static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }

    private static double luminance(int color) {
        double result = 0;
        double[] factors = {.2126, .7152, .0722};
        for (int i = 0; i < 3; i++) {
            double c = (color >>> (16 - i * 8) & 255) / 255.0;
            result += factors[i] * (c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4));
        }
        return result;
    }

    private static void backgroundPolicy() {
        var defaults = LibraryBackground.restore(java.util.Map.of());
        if (!defaults.equals(LibraryBackground.defaults()) || defaults.mode() != LibraryBackground.Mode.SOLID)
            throw new AssertionError("solid navy default");
        expect(BrandColors.BACKGROUND, defaults.baseColor(false), "default background colour");
        var wallpaper = LibraryBackground.restore(java.util.Map.of(
                LibraryBackground.MODE, "WALLPAPER", LibraryBackground.FIRST, "FOREST",
                LibraryBackground.SECOND, "PLUM", LibraryBackground.BRIGHTNESS, 30,
                LibraryBackground.BLUR, 0, LibraryBackground.WALLPAPER, "content://local/wallpaper"));
        if (wallpaper.mode() != LibraryBackground.Mode.WALLPAPER || wallpaper.effectiveMode(false) != wallpaper.mode()
                || wallpaper.effectiveMode(true) != LibraryBackground.Mode.SOLID
                || !wallpaper.wallpaper().equals("content://local/wallpaper"))
            throw new AssertionError("profile wallpaper and contrast override");
        expect(0xff000000, wallpaper.baseColor(true), "high contrast supersedes custom background");
        expect(178, wallpaper.shadeAlpha(), "image dimming ceiling");
        var malformed = LibraryBackground.restore(java.util.Map.of(LibraryBackground.MODE, "future",
                LibraryBackground.FIRST, 123, LibraryBackground.BRIGHTNESS, 100,
                LibraryBackground.BLUR, -20, LibraryBackground.WALLPAPER, "file:///private"));
        if (!malformed.equals(defaults)) throw new AssertionError("invalid settings fall back safely");
        if (!LibraryBackground.restore(java.util.Map.of()).equals(defaults))
            throw new AssertionError("separate default profile");
        int[] flat = {0xff204060,0xff204060,0xff204060,0xff204060};
        if (!java.util.Arrays.equals(flat, LibraryBackground.blurPixels(flat, 2, 2, 26)))
            throw new AssertionError("uniform color survives blur");
        int[] edge = {0xff000000, 0xffffffff, 0xff000000};
        int[] blurred = LibraryBackground.blurPixels(edge, 3, 1, 1);
        if (!java.util.Arrays.equals(blurred, new int[]{0xff555555,0xff555555,0xff555555}))
            throw new AssertionError("clamped separable blur");
        if (edge[1] != 0xffffffff || LibraryBackground.blurPixels(edge, 3, 1, 0) == edge)
            throw new AssertionError("blur does not mutate source");
    }

    private static void move(int index, int count, int columns, Direction direction, int expected) {
        expect(expected, LibraryGrid.neighbor(index, count, columns, direction), direction + " from " + index);
    }

    private static void expect(int expected, int actual, String reason) {
        if (expected != actual) throw new AssertionError(reason + ": expected " + expected + ", got " + actual);
    }
}

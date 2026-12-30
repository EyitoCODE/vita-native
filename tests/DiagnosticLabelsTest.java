package dev.vitanative.library;

/** Synthetic source fixture; run only on the authorized final candidate. */
public final class DiagnosticLabelsTest {
    public static void main(String[] args) {
        require(DeviceReport.label("Adreno (TM) 740").equals("Adreno (TM) 740"));
        require(DeviceReport.label("/private/path").equals("Unknown"));
        require(DeviceReport.label("id@example.test").equals("Unknown"));
        require(DeviceReport.glDriverVersion("OpenGL ES 3.2 V@512.0 (private/path id@example.test)")
                .equals("OpenGL ES 3.2 / Qualcomm V@512.0"));
        require(DeviceReport.glDriverVersion("OpenGL ES 3.2 Mesa 24.2.5 private suffix")
                .equals("OpenGL ES 3.2 / Mesa 24.2.5"));
        require(DeviceReport.glDriverVersion("unrecognized private suffix").equals("Unknown"));
    }
    private static void require(boolean value) { if (!value) throw new AssertionError("Unsafe diagnostic label"); }
}

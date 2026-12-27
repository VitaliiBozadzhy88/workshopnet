package com.workshopnet.aligner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Starts the matching station app (wheel alignment, brake tester, emission tester or oil management) in its own JVM, with the same module path / class path
 * as the running application (used by the DMS "Open Station" button).
 */
public final class StationLauncher {

    private StationLauncher() {}

    /** Station app for an equipment model from the DMS list. */
    public static String mainClassFor(String model) {
        String m = model == null ? "" : model.toLowerCase(Locale.ROOT);
        if (m.contains("coating gauge")) return "com.workshopnet.coating.CoatingApp";
        if (m.contains("workshop-net visual inspection")) return "com.workshopnet.inspection.InspectionApp";
        if (m.contains("workshop-net tpms")) return "com.workshopnet.tpms.TpmsApp";
        if (m.contains("noise meter")) return "com.workshopnet.noise.NoiseApp";
        if (m.startsWith("maha lps")) return "com.workshopnet.dyno.LpsApp";
        if (m.contains("workshop-net dyno")) return "com.workshopnet.dyno.WnDynoApp";
        if (m.contains("atf unit") || m.startsWith("generic workshop-net atf")) return "com.workshopnet.atf.AtfApp";
        if (m.startsWith("bosch acs")) return "com.workshopnet.ac.AcsApp";
        if (m.startsWith("waeco asc") || m.startsWith("dometic waeco asc") || m.startsWith("dometic asc")) return "com.workshopnet.ac.AscApp";
        if (m.startsWith("beissbarth acsafe")) return "com.workshopnet.ac.AcSafeApp";
        if (m.startsWith("hella gutmann mega macs") || m.startsWith("hella mega macs")) return "com.workshopnet.diag.MegaMacsApp";
        if (m.startsWith("bosch kts")) return "com.workshopnet.diag.KtsApp";
        if (m.startsWith("beissbarth icperform diag") || m.startsWith("beissbarth diag")) return "com.workshopnet.diag.BeissbarthDiagApp";
        if (m.startsWith("hofmann geodyna")) return "com.workshopnet.balancer.GeodynaApp";
        if (m.startsWith("beissbarth g.50") || m.startsWith("beissbarth g50")) return "com.workshopnet.balancer.G50App";
        if (m.startsWith("hunter smartweight") || m.startsWith("hunter road force")) return "com.workshopnet.balancer.SmartWeightApp";
        if (m.startsWith("hella gutmann seg")) return "com.workshopnet.headlight.SegApp";
        if (m.startsWith("beissbarth mld")) return "com.workshopnet.headlight.Mld815App";
        if (m.startsWith("bosch htd")) return "com.workshopnet.headlight.Htd815App";
        if (m.startsWith("beissbarth st")) return "com.workshopnet.sideslip.St600App";
        if (m.startsWith("bosch sdl 41")) return "com.workshopnet.sideslip.Sdl410App";
        if (m.startsWith("beissbarth sa")) return "com.workshopnet.suspension.Sa640App";
        if (m.startsWith("bosch sdl")) return "com.workshopnet.suspension.SdlApp";
        if (m.startsWith("maha msd")) return "com.workshopnet.suspension.MsdApp";
        if (m.startsWith("bosch bea")) return "com.workshopnet.emission.BoschBeaApp";
        if (m.startsWith("maha met")) return "com.workshopnet.emission.MahaMetApp";
        if (m.startsWith("bosch bsa")) return "com.workshopnet.brake.BoschBsaApp";
        if (m.startsWith("beissbarth bd")) return "com.workshopnet.brake.BeissbarthBdApp";
        if (m.startsWith("graco")) return "com.workshopnet.oil.GracoPulseApp";
        if (m.startsWith("samoa")) return "com.workshopnet.oil.SamoaNexuApp";
        if (m.startsWith("beissbarth")) return "com.workshopnet.aligner.BeissbarthAlignerApp";
        if (m.startsWith("bosch")) return "com.workshopnet.aligner.BoschAlignerApp";
        return "com.workshopnet.aligner.WheelAlignerApp";
    }

    public static Process launch(String model, String dLoc) throws IOException {
        String main = mainClassFor(model);
        String java = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        String mp = System.getProperty("jdk.module.path");
        String cp = System.getProperty("java.class.path");
        if (mp != null && !mp.isBlank()) {
            cmd.add("--module-path");
            cmd.add(mp);
            if (cp != null && !cp.isBlank()) {
                cmd.add("-cp");
                cmd.add(cp);
            }
            cmd.add("-m");
            cmd.add("com.workshopnet/" + main);
        } else {
            cmd.add("-cp");
            cmd.add(cp);
            cmd.add(main);
        }
        if (model != null && !model.isBlank()) cmd.add("--model=" + model);
        if (dLoc != null && !dLoc.isBlank()) cmd.add("--dloc=" + dLoc);
        return new ProcessBuilder(cmd).inheritIO().start();
    }
}

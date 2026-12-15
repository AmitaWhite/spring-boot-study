package com.example.demo.notes.ddl;

import com.example.demo.notes.ddl.common.Opt;
import com.example.demo.notes.ddl.sc.AlgoLab;
import com.example.demo.notes.ddl.sc.BackfillLab;
import com.example.demo.notes.ddl.sc.CompatLab;
import com.example.demo.notes.ddl.sc.InstantLab;
import com.example.demo.notes.ddl.sc.MdlLab;
import com.example.demo.notes.ddl.sc.OnlineLogLab;

/** docs/notes/ddl 실험의 시작점. ./gradlew -q ddlLab -Pscenario=mdl */
public final class DdlLab {

    private DdlLab() {
    }

    public static void main(String[] args) throws Exception {
        Opt o = new Opt(args);
        String sc = o.str("scenario", "mdl");
        switch (sc) {
            case "mdl" -> MdlLab.run(o);
            case "algo" -> AlgoLab.run(o);
            case "instant" -> InstantLab.run(o);
            case "onlinelog" -> OnlineLogLab.run(o);
            case "compat" -> CompatLab.run(o);
            case "backfill" -> BackfillLab.run(o);
            case "down" -> com.example.demo.notes.ddl.common.Box.down();
            default -> throw new IllegalArgumentException("모르는 시나리오: " + sc);
        }
        System.exit(0);
    }
}

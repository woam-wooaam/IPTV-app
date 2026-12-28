import fr.moniptv.core.*;
import java.io.*;
import java.util.*;
public class HistoryTest {
  static int bad;
  static void eq(Object got, Object want) { if (!Objects.equals(String.valueOf(got), String.valueOf(want))) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got + "  (" + new Throwable().getStackTrace()[1].getLineNumber() + ")"); } }
  static Channel ch(String n, String show) { Channel c = new Channel(); c.name = n; c.url = "http://h/u/p/" + n; c.type = show == null ? 1 : 2; c.show = show; return c; }
  static String s(History h) { StringBuilder b = new StringBuilder(); for (History.Entry e : h.list()) b.append(e.name).append('@').append(e.position / 1000).append(' '); return b.toString().trim(); }
  public static void main(String[] z) throws Exception {
    File f = new File(z[0]); long m = 60_000; History h = new History(f); Channel a = ch("A", null), b = ch("B", null), e1 = ch("E1", "series:x"), e2 = ch("E2", "series:x");
    h.update(a, 10_000, 90 * m, null); eq(s(h), ""); h.update(a, 20 * m, 90 * m, null); h.update(b, 5 * m, 100 * m, null); eq(s(h), "B@300 A@1200"); h.update(a, 25 * m, 90 * m, null); eq(s(h), "A@1500 B@300"); eq(h.get(a.url).percent(), 27);
    h.update(a, 15_000, 90 * m, null); eq(s(h), "A@15 B@300"); h.update(a, 2_000, 90 * m, null); eq(s(h), "A@15 B@300"); h.update(a, 86 * m, 90 * m, null); eq(s(h), "B@300");
    h.update(e1, 10 * m, 40 * m, e2); eq(s(h), "E1@600 B@300"); h.update(e1, 39 * m, 40 * m, e2); eq(s(h), "E2@0 B@300"); eq(h.ofShow("series:x").name, "E2"); h.update(e1, 3 * m, 40 * m, e2); eq(s(h), "E1@180 B@300"); h.update(e2, 39 * m, 40 * m, null); eq(s(h), "B@300");
    h.update(b, 5 * m, 0, null); eq(s(h), "B@300"); eq(History.finished(118 * m, 120 * m), true); eq(History.finished(110 * m, 120 * m), false); eq(History.finished(60_000, 90_000), false); eq(History.finished(0, 0), false);
    h.save(); h = new History(f); eq(s(h), "B@300"); eq(h.get(b.url).channel().type, 1); h.replace("/u/p/", "/v/q/"); eq(h.get("http://h/v/q/B") != null, true);
    for (int i = 0; i < 150; i++) h.update(ch("n" + i, null), m, 90 * m, null); eq(h.list().size(), 100); h.remove(ch("n149", null)); eq(h.list().get(0).name, "n148");
    try (Writer w = new FileWriter(f)) { w.write("[{abîmé"); } eq(new History(f).list().size(), 0);
    System.out.println(bad == 0 ? "reprise : tests OK" : bad + " echecs");
  }
}

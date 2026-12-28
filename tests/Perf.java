import fr.moniptv.core.*;
import java.io.*;
import java.util.*;
/** Rough timings on a large list: Perf playlist.m3u channels.csv logos.csv. Compare before and after a change; a TV box is many times slower. */
public class Perf {
  static long mem() { for (int i = 0; i < 3; i++) System.gc(); return (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1000000; }
  static long t; static void lap(String s) { long n = System.nanoTime(); System.out.printf("%-34s %6d ms%n", s, (n - t) / 1000000); t = System.nanoTime(); }
  public static void main(String[] a) throws Exception {
    long m = mem(); t = System.nanoTime(); List<Channel> l = new M3uParser().parse(new BufferedInputStream(new FileInputStream(a[0]))); lap("lecture " + l.size()); System.out.println("mémoire " + (mem() - m) + " Mo"); t = System.nanoTime();
    List<Channel> s = Shows.group(l); lap("séries " + s.size());
    LogoIndex x = new LogoIndex(new FileInputStream(a[1]), new FileInputStream(a[2])); lap("base de logos"); int n = 0; for (Channel c : l) if (x.find(c) != null) n++; lap("recherche de logos");
    n = 0; for (Channel c : l) if (c.type == 1 && c.inCountry("FR") && c.searchKey().contains("film")) n++; lap("premier filtre avec recherche");
    for (int i = 0; i < 2000; i++) Countries.label(i % 2 == 0 ? "FR" : "GB"); lap("2000 noms de pays");
  }
}

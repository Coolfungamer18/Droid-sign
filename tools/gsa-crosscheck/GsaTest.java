import com.droidsign.app.authentication.gsa.*;
import java.nio.file.*;
import java.util.*;

public class GsaTest {
    static Map<String,String> v = new HashMap<>();
    static byte[] hex(String s){ byte[] o=new byte[s.length()/2]; for(int i=0;i<o.length;i++) o[i]=(byte)Integer.parseInt(s.substring(2*i,2*i+2),16); return o; }
    static String hx(byte[] b){ StringBuilder sb=new StringBuilder(); for(byte x:b) sb.append(String.format("%02x",x&0xff)); return sb.toString(); }
    static int fails = 0;
    static void check(String name, boolean ok){ System.out.println((ok?"PASS ":"FAIL ")+name); if(!ok) fails++; }
    public static void main(String[] args) throws Exception {
        for (String line : Files.readAllLines(Paths.get("vectors.txt"))) { int i=line.indexOf('='); v.put(line.substring(0,i), line.substring(i+1)); }
        String password = new String(hex(v.get("password")), "UTF-8");
        byte[] salt = hex(v.get("salt")); int iters = Integer.parseInt(v.get("iters"));
        byte[] pS2k = GsaSrp.derivePassword(password, salt, iters, "s2k");
        byte[] pFo = GsaSrp.derivePassword(password, salt, iters, "s2k_fo");
        check("PBKDF2 s2k", hx(pS2k).equals(v.get("p_s2k")));
        check("PBKDF2 s2k_fo", hx(pFo).equals(v.get("p_fo")));

        GsaSrp srp = new GsaSrp(new String(hex(v.get("username")), "UTF-8"), hex(v.get("a")));
        check("public A", hx(srp.publicA()).equals(v.get("A")));
        byte[] m1 = srp.processChallenge(pS2k, salt, hex(v.get("B")));
        check("M1 matches independent server", m1 != null && hx(m1).equals(v.get("M1")));
        check("session key K", hx(srp.sessionKey()).equals(v.get("K")));
        check("verify M2", srp.verifySession(hex(v.get("M2"))));
        check("reject bad M2", !srp.verifySession(new byte[32]));
        check("reject B=0", new GsaSrp("x").processChallenge(pS2k, salt, new byte[]{0}) == null);

        byte[] spd = GsaSrp.decryptSpd(srp.sessionKey(), hex(v.get("spd_cipher")));
        Map<String,Object> m = PlistCodec.decode(spd);
        check("spd decrypt + plist", "000123-45-abc".equals(m.get("adsid")) && "tok==".equals(m.get("GsIdmsToken")) && Long.valueOf(7).equals(m.get("n")));

        // plist written by Python plistlib (has DOCTYPE, data, bool, int, array)
        Map<String,Object> pd = PlistCodec.decode(Files.readAllBytes(Paths.get("py_plist.xml")));
        Map<?,?> req = (Map<?,?>) pd.get("Request");
        check("decode python plist", Arrays.equals((byte[]) req.get("A2k"), new byte[]{0,1,(byte)0xff})
            && "a&b<c>@x.com".equals(req.get("u")) && Boolean.TRUE.equals(req.get("bootstrap"))
            && Boolean.FALSE.equals(req.get("pbe")) && Long.valueOf(17106176).equals(req.get("X-Apple-I-MD-RINFO"))
            && ((List<?>) req.get("ps")).size() == 2);
        // re-encode and write for Python to parse back
        Files.write(Paths.get("java_plist.xml"), PlistCodec.encode(pd));
        System.out.println(fails == 0 ? "ALL JAVA CHECKS PASSED" : (fails + " FAILURES"));
        System.exit(fails == 0 ? 0 : 1);
    }
}

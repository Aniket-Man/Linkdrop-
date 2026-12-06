package app.linkdrop;
import java.util.*;
public final class CronetPolicyTest {
    private static void check(boolean x){if(!x)throw new AssertionError();}
    public static void main(String[] args){
        check(CronetPolicy.exactLength("5610000000",5610000000L)==5610000000L);
        check(CronetPolicy.exactLength("1e6",0)==-1);
        check(CronetPolicy.exactLength("100",99)==-1);
        check(CronetPolicy.exactLength("9999999999999999999",0)==-1);
        check(CronetPolicy.protocolLabel("h3").contains("HTTP/3"));
        check(!CronetPolicy.protocolLabel("h2").contains("HTTP/3"));
        check(!CronetPolicy.protocolLabel(null).contains("HTTP/3"));
        check(!CronetPolicy.protocolLabel("quic/1+spdy/3").contains("HTTP/3"));
        Map<String,List<String>> h=new HashMap<>();h.put("Content-Length",List.of("100"));
        check(CronetPolicy.header(h,"content-length").equals("100"));
        h.put("content-length",List.of("101"));check(CronetPolicy.header(h,"Content-Length").equals("invalid"));
        System.out.println("Cronet length, headers and negotiated-protocol policy passed");
    }
}

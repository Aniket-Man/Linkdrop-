package app.linkdrop;
public final class DirectFilePolicyTest {
 static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
 public static void main(String[] args){
    check(DirectFilePolicy.parse("https://example.org/archive.zip?token=a%2Bb")!=null,"direct URL");
    for(String u:new String[]{"file:///etc/passwd","ftp://example.org/file","https://u:p@example.org/file","https://localhost/a","https://127.0.0.1/a","https://[::1]/a","https://host.local/a","https://example.org:8080/a","https://example.org/a#b","https://example.org./a","https://example.org/a\nb"})
      check(DirectFilePolicy.parse(u)==null,"reject "+u);
    check(DirectFilePolicy.filename("../../test.zip").equals("_.._test.zip"),"safe path");
    check(DirectFilePolicy.filename("..").equals("download"),"empty filename fallback");
    check(DirectFilePolicy.filename("a\u202eb.zip").equals("a_b.zip"),"remove bidi control");
    check(DirectFilePolicy.rangeResponse(0,99,200,"bytes 0-99/200",206),"valid range");
    check(!DirectFilePolicy.rangeResponse(0,99,200,"bytes 0-99/201",206),"identity mismatch");
    check(!DirectFilePolicy.rangeResponse(0,99,200,"bytes 0-99/200",200),"server ignored range");
    check(DirectFilePolicy.canResume("\"abc\"","\"abc\"",200,200),"strong etag");
    check(!DirectFilePolicy.canResume("W/\"abc\"","W/\"abc\"",200,200),"weak etag");
    check(!DirectFilePolicy.canResume("\"abc\"","\"def\"",200,200),"changed entity");
    System.out.println("Direct-file URL, filename and representation policy passed");
 }
}

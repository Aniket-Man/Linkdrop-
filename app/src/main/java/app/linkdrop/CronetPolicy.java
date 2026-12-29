package app.linkdrop;
import java.util.*;
final class CronetPolicy {
    static long exactLength(String value,long expected){
        if(value==null||!value.matches("[0-9]{1,19}"))return -1;
        try{long size=Long.parseLong(value);return size>0&&(expected<=0||size==expected)?size:-1;}catch(NumberFormatException ex){return -1;}
    }
    static String protocolLabel(String protocol){
        return protocol!=null&&protocol.startsWith("h3")?"Cronet · HTTP/3":
            protocol!=null&&protocol.startsWith("quic")?"Cronet · QUIC":
            "h2".equals(protocol)?"Cronet · HTTP/2":"http/1.1".equals(protocol)?"Cronet · HTTP/1.1":"Cronet";
    }
    static String header(Map<String,List<String>> map,String name){
        String result="";boolean found=false;
        for(Map.Entry<String,List<String>> item:map.entrySet())if(name.equalsIgnoreCase(item.getKey())){
            if(found||item.getValue().size()!=1)return "invalid";
            found=true;result=item.getValue().get(0);
        }
        return result;
    }
    private CronetPolicy(){}
}

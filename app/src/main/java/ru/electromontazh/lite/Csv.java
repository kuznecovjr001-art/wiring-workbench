package ru.electromontazh.lite;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Semicolon/comma/tab CSV, UTF-8 or legacy CP1251, quote-aware. */
final class Csv {
    private Csv() {}
    static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch(CharacterCodingException e) { return new String(bytes,Charset.forName("windows-1251")); }
    }
    /** True when {@link #decode} read the bytes as windows-1251: the import preview says so (a broken UTF-8 file looks like that too). */
    static boolean legacy(byte[] bytes) {
        try { StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)); return false; }
        catch(CharacterCodingException e) { return true; }
    }
    static List<List<String>> parse(String source) {
        if(source.startsWith("\uFEFF"))source=source.substring(1);
        char sep=separator(source);
        List<List<String>> rows=new ArrayList<>();List<String> fields=new ArrayList<>();
        StringBuilder cell=new StringBuilder();boolean quoted=false;
        for(int i=0;i<source.length();i++) {
            char ch=source.charAt(i);
            if(ch=='"') {
                if(quoted && i+1<source.length() && source.charAt(i+1)=='"') { cell.append('"');i++; }
                else quoted=!quoted;
            } else if(ch==sep && !quoted) {
                fields.add(cell.toString().trim());cell.setLength(0);
            } else if((ch=='\n'||ch=='\r') && !quoted) {
                if(ch=='\r'&&i+1<source.length()&&source.charAt(i+1)=='\n')i++;
                fields.add(cell.toString().trim());cell.setLength(0);
                if(!isBlank(fields)) rows.add(fields);
                fields=new ArrayList<>();
            } else cell.append(ch);
        }
        if(quoted)throw new IllegalArgumentException("Unclosed quote in CSV.");
        fields.add(cell.toString().trim());if(!isBlank(fields))rows.add(fields);
        return rows;
    }
    static char separator(String s) {
        int semi=0,comma=0,tab=0;boolean quoted=false;
        for(int i=0;i<s.length();i++){
            char ch=s.charAt(i);if(ch=='"'){
                if(quoted&&i+1<s.length()&&s.charAt(i+1)=='"'){i++;continue;}
                quoted=!quoted;
            } else if(!quoted) {
                if(ch=='\n'||ch=='\r')break;
                if(ch==';')semi++;if(ch==',')comma++;if(ch=='\t')tab++;
            }
        }
        return semi>=comma&&semi>=tab?';':(tab>=comma?'\t':',');
    }
    static boolean isBlank(List<String> row) {
        for(String cell:row)if(!cell.trim().isEmpty())return false;
        return true;
    }
    static Map<String,Integer> header(List<String> row) {
        Map<String,Integer> out=new HashMap<>();
        for(int i=0;i<row.size();i++)out.put(row.get(i).trim().toLowerCase(Locale.ROOT).replace('ё','е'),i);
        return out;
    }
    static String get(List<String> row, Map<String,Integer> map, String... names) {
        for(String n:names){Integer index=map.get(n.toLowerCase(Locale.ROOT).replace('ё','е'));
            if(index!=null && index<row.size())return row.get(index).trim();}
        return "";
    }
    static String escape(String s) {
        if(s==null)return "";
        if(s.indexOf(';')>=0||s.indexOf('"')>=0||s.indexOf('\n')>=0||s.indexOf('\r')>=0)
            return '"'+s.replace("\"","\"\"")+'"';
        return s;
    }
    static String row(String... cells) {
        StringBuilder b=new StringBuilder();
        for(int i=0;i<cells.length;i++){if(i>0)b.append(';');b.append(escape(cells[i]));}
        return b.append("\r\n").toString();
    }
    static double qty(String s,double fallback) {
        if(s==null||s.trim().isEmpty())return fallback;
        double value=Double.parseDouble(s.trim().replace(',','.').replace(" ",""));
        if(!Double.isFinite(value)||value<0)throw new NumberFormatException("Invalid quantity: "+s);
        return value;
    }
}

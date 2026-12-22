package eu.lerenard.ilo;

import static org.junit.Assert.*;
import java.io.File;
import java.util.*;
import java.util.regex.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.*;

public class ResourceConsistencyTest {
 @Test public void keysAndFormatPlaceholdersMatch() throws Exception {
  File base=new File("src/main/res");
  File en=new File(base,"values"), fr=new File(base,"values-fr");
  for(File file: Objects.requireNonNull(en.listFiles((d,n)->n.startsWith("strings")&&n.endsWith(".xml")))) {
   File translated=new File(fr,file.getName()); assertTrue(translated.isFile());
   Map<String,String> a=read(file), b=read(translated); assertEquals(file.getName()+" keys",a.keySet(),b.keySet());
   for(String key:a.keySet()) assertEquals(file.getName()+":"+key, placeholders(a.get(key)), placeholders(b.get(key)));
  }
 }
 private static Map<String,String> read(File f) throws Exception {
  Map<String,String> out=new TreeMap<>(); Document d=DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f);
  NodeList nodes=d.getElementsByTagName("string"); for(int i=0;i<nodes.getLength();i++){Element e=(Element)nodes.item(i);out.put(e.getAttribute("name"),e.getTextContent());}
  nodes=d.getElementsByTagName("item"); for(int i=0;i<nodes.getLength();i++){Element e=(Element)nodes.item(i);Node p=e.getParentNode(); if(p instanceof Element && "plurals".equals(((Element)p).getTagName())) out.put(((Element)p).getAttribute("name")+"."+e.getAttribute("quantity"),e.getTextContent());}
  return out;
 }
 private static Set<String> placeholders(String s){Set<String>x=new TreeSet<>();Matcher m=Pattern.compile("\\\\?%(?:[0-9]+\\$)?[0-9]*[sd]|\\{[0-9]+}").matcher(s);while(m.find())x.add(m.group());return x;}
}

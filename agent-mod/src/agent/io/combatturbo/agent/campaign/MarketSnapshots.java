package io.combatturbo.agent.campaign;
import java.util.*;
public final class MarketSnapshots {
 private MarketSnapshots(){}
 public static Iterator<?> iterator(List<?> list){
  if(list!=null&&list.getClass()==ArrayList.class&&list.isEmpty())return Collections.emptyIterator();
  return new ArrayList<>(list).iterator();
 }
}
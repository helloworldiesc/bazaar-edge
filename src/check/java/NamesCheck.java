import dev.bazaaredge.engine.Market;
import dev.bazaaredge.engine.Names;

import java.util.HashMap;
import java.util.Map;

/** Every shard's name must be recognised, and belong to one product only. gradlew names */
public class NamesCheck {
    public static void main(String[] args) throws Exception {
        Map<String, String> bySig = new HashMap<>();
        int clash = 0, shards = 0;
        for (String id : Market.fetch().products.keySet()) {
            if (!id.startsWith("SHARD_")) continue;
            shards++;
            String old = bySig.put(Names.signature(Names.display(id)), id);
            if (old != null) { clash++; System.out.println("same name: " + old + " and " + id); }
        }
        for (String s : new String[]{"Zealot Bruiser Shard", "Zealot Shard", "Special Zealot Shard", "Earthworm Shard", "Wither Spectre Shard"})
            System.out.println(s + " -> " + bySig.get(Names.signature(s)));
        System.out.println(shards + " shards, " + clash + " sharing a name");
    }
}

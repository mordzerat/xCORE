package xcore.agent;

import com.fs.starfarer.api.combat.ShipAPI;
import java.lang.reflect.Proxy;
import java.util.*;

public class CombatCacheTest {
    public static void main(String[] args) {
        Local.game();
        AiPass.crowded = true;
        View.running = true;
        Object a = new Object(), b = new Object();
        List<?>[][] grid = {{List.of(a), null}, {List.of(b, a), List.of(a)}};
        var set = CombatCache.nearby(grid, 2, 2, -2, 2, 0, 1);
        assert set == CombatCache.nearby(grid, 2, 2, 0, 1, 0, 1);
        assert List.copyOf(set).equals(List.of(a,b));
        assert set.iterator().next() == set.iterator().next();
        var ship = (ShipAPI) Proxy.newProxyInstance(ShipAPI.class.getClassLoader(), new Class[]{ShipAPI.class},
            (p,m,v) -> m.getName().equals("isFighter") ? Boolean.TRUE : null);
        var fleet = new HashSet<>(Set.of(a));
        CombatCache.remember(null, fleet, ship);
        assert CombatCache.find(fleet, ship).value() == null;
        assert CombatCache.find(new HashSet<>(fleet), ship) == null;
        fleet.add(b);
        assert CombatCache.find(fleet, ship) == null;
        for (int i = 0; i < 50; i++) {
            AiPass.pass++;
            float f = CombatCache.retry(1, ship);
            assert f >= .8f && f <= 1.2f;
        }
        CombatCache.clear();
        grid[0][0] = List.of(b);
        assert CombatCache.nearby(grid, 2, 2, 0, 1, 0, 1).iterator().next() == b;
        View.running = false;
        assert CombatCache.retry(1, ship) == 1;
        RemovalIndex.begin();
        try {
            ArrayList<Object> list = new ArrayList<>();
            for (int i=0; i<6000; i++) list.add(new Object());
            ArrayList<Object> expected = new ArrayList<>(list);
            Random random = new Random(28);
            for (int i=0; i<5300; i++) {
                if (i == 30) { list.add(a); expected.add(a); }
                assert RemovalIndex.remove(list, expected.remove(random.nextInt(expected.size())));
                assert list.equals(expected);
            }
        } finally { RemovalIndex.end(); }
        System.out.println("CombatCacheTest passed");
    }
}

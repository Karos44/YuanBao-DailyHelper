package local.yuanbao.helper;

import java.util.*;

public final class MallCatalog {
    public static final class Item {
        public final String category;
        public final String name;
        public final int cost;

        public Item(String category, String name, int cost) {
            this.category = category;
            this.name = name;
            this.cost = cost;
        }
    }

    public static final String[] CATEGORIES = {
        "QQ会员",
        "喜马拉雅",
        "豪华绿钻",
        "酷狗音乐",
        "腾讯视频",
        "腾讯体育",
        "QQ浏览器",
        "生活与游戏权益"
    };

    public static final Item[] ITEMS = {
        // QQ会员
        new Item("QQ会员", "QQ超级会员1天卡", 10000),
        new Item("QQ会员", "QQ超级会员3天卡", 30000),
        new Item("QQ会员", "QQ超级会员月卡", 200000),
        // 喜马拉雅
        new Item("喜马拉雅", "喜马拉雅会员1天卡", 10000),
        new Item("喜马拉雅", "喜马拉雅会员3天卡", 30000),
        new Item("喜马拉雅", "喜马拉雅会员5天卡", 50000),
        new Item("喜马拉雅", "喜马拉雅会员7天卡", 70000),
        new Item("喜马拉雅", "喜马拉雅会员月卡", 250000),
        // 豪华绿钻 (QQ音乐)
        new Item("豪华绿钻", "豪华绿钻VIP1天卡", 12000),
        new Item("豪华绿钻", "豪华绿钻VIP3天卡", 35000),
        new Item("豪华绿钻", "豪华绿钻VIP月卡", 250000),
        // 酷狗音乐
        new Item("酷狗音乐", "酷狗音乐1天卡", 12000),
        new Item("酷狗音乐", "酷狗音乐3天卡", 35000),
        new Item("酷狗音乐", "酷狗音乐月卡", 250000),
        // 腾讯视频
        new Item("腾讯视频", "腾讯视频VIP1天卡", 30000),
        new Item("腾讯视频", "腾讯视频VIP3天卡", 80000),
        new Item("腾讯视频", "腾讯视频VIP7天卡", 150000),
        new Item("腾讯视频", "腾讯视频VIP月卡", 250000),
        new Item("腾讯视频", "腾讯视频VIP季卡", 500000),
        // 腾讯体育
        new Item("腾讯体育", "腾讯体育SVIP卡1天卡", 60000),
        new Item("腾讯体育", "腾讯体育SVIP卡3天卡", 90000),
        new Item("腾讯体育", "腾讯体育SVIP卡5天卡", 125000),
        new Item("腾讯体育", "腾讯体育SVIP卡7天卡", 150000),
        // QQ浏览器
        new Item("QQ浏览器", "QQ浏览器工具卡1天", 12000),
        new Item("QQ浏览器", "QQ浏览器悦读卡1天", 12000),
        new Item("QQ浏览器", "QQ浏览器工具卡3天", 35000),
        new Item("QQ浏览器", "QQ浏览器悦读卡3天", 35000),
        // 生活与游戏权益
        new Item("生活与游戏权益", "钻石×10", 10000),
        new Item("生活与游戏权益", "京东E卡2元", 30000),
        new Item("生活与游戏权益", "3元话费券", 30000),
        new Item("生活与游戏权益", "腾讯出行4元打车券", 40000),
        new Item("生活与游戏权益", "腾讯出行5元打车券", 50000),
        new Item("生活与游戏权益", "京东E卡5元", 75000),
        new Item("生活与游戏权益", "腾讯出行8元打车券", 80000),
        new Item("生活与游戏权益", "5元话费券", 100000),
        new Item("生活与游戏权益", "京东E卡10元", 150000),
        new Item("生活与游戏权益", "10元话费券", 200000),
        new Item("生活与游戏权益", "15元话费券", 300000)
    };

    public static Item findByName(String name) {
        String key = Rules.normalized(name);
        if (key.isEmpty()) return null;
        for (Item item : ITEMS) {
            if (Rules.normalized(item.name).equals(key)) return item;
        }
        return null;
    }

    /** Returns selected items sorted from lowest points cost to highest (conservative-first strategy). */
    public static List<Item> sortedForRedeem(Collection<String> selectedNames) {
        List<Item> result = new ArrayList<>();
        if (selectedNames == null || selectedNames.isEmpty()) return result;
        Set<String> keys = new HashSet<>();
        for (String s : selectedNames) {
            String k = Rules.normalized(s);
            if (!k.isEmpty()) keys.add(k);
        }
        for (Item item : ITEMS) {
            if (keys.contains(Rules.normalized(item.name))) {
                result.add(item);
            }
        }
        Collections.sort(result, (a, b) -> Integer.compare(a.cost, b.cost));
        return result;
    }

    /** Filters items by case-insensitive keyword matching either item name, category, or cost. */
    public static List<Item> search(String query) {
        String q = Rules.normalized(query).toLowerCase(Locale.ROOT);
        List<Item> out = new ArrayList<>();
        for (Item item : ITEMS) {
            if (q.isEmpty()
                || Rules.normalized(item.name).toLowerCase(Locale.ROOT).contains(q)
                || Rules.normalized(item.category).toLowerCase(Locale.ROOT).contains(q)
                || String.valueOf(item.cost).contains(q)) {
                out.add(item);
            }
        }
        return out;
    }

    public static String formatCost(int cost) {
        if (cost >= 10000 && cost % 10000 == 0) return (cost / 10000) + "万积分";
        if (cost >= 10000 && cost % 1000 == 0) return String.format(Locale.US, "%.1f万积分", cost / 10000f);
        return cost + "积分";
    }

    public static String greetingForHour(int hour) {
        if (hour < 5) return "凌晨好";
        if (hour < 11) return "早上好";
        if (hour < 14) return "中午好";
        if (hour < 18) return "下午好";
        return "晚上好";
    }
}

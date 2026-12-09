package com.blacktail92.whatiwannashowu.share;

/**
 * 可分享内容的类型。
 *
 * <p><b>id 是网络协议的一部分：不能改、不能重排</b>。它会被写进分享包里，用来告诉接收端
 * "这段数据是物品还是流体"。以后加新类型只能往后面追加。
 */
public enum ShareType {
    /** 物品：{@code ItemStack}。 */
    ITEM(0),
    /** 流体：{@code FluidStack}（JEI 里那些不是桶的液体就是它）。 */
    FLUID(1);

    private final int id;

    ShareType(int id) {
        this.id = id;
    }

    public int id() {
        return this.id;
    }

    /**
     * 按 id 反查。
     *
     * @return 找不到时返回 {@code null}（例如对方装的是更新版本的 mod），由调用方决定怎么降级
     */
    public static ShareType byId(int id) {
        for (var type : values()) {
            if (type.id == id) return type;
        }
        return null;
    }
}

package com.mealhub.seckill.model;

/**
 * 秒杀订单状态，用于前端轮询。
 * <ul>
 *   <li>{@link #PENDING} Redis 扣库存成功，等待 MySQL 异步落库</li>
 *   <li>{@link #SUCCESS} MySQL 已落库</li>
 *   <li>{@link #CANCELLED} 超时取消</li>
 *   <li>{@link #UNKNOWN} 无效 orderId 或状态已过期</li>
 * </ul>
 */
public enum SeckillOrderStatus {
    PENDING,
    SUCCESS,
    CANCELLED,
    UNKNOWN
}

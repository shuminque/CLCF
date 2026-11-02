// 使用浏览器本地日期，避免北京时间凌晨被 UTC 日期回退一天。
function shipmentToday() {
    const now = new Date();
    return [now.getFullYear(), String(now.getMonth() + 1).padStart(2, '0'),
        String(now.getDate()).padStart(2, '0')].join('-');
}

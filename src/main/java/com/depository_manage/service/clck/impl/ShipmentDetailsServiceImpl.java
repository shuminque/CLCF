package com.depository_manage.service.clck.impl;

import com.depository_manage.entity.ShipmentDetails;
import com.depository_manage.pojo.ArrivalNoticeRow;
import com.depository_manage.mapper.clck.ShipmentDetailsMapper;
import com.depository_manage.service.clck.ShipmentDetailsService;
import com.depository_manage.utils.ObjectFormatUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ShipmentDetailsServiceImpl implements ShipmentDetailsService {

    private final ShipmentDetailsMapper shipmentDetailsMapper;

    @Autowired
    public ShipmentDetailsServiceImpl(ShipmentDetailsMapper shipmentDetailsMapper) {
        this.shipmentDetailsMapper = shipmentDetailsMapper;
    }

    @Override
    public List<Map<String, String>> getMaterialOptions(String steelMill) {
        return shipmentDetailsMapper.selectMaterialOptions(steelMill);
    }

    @Override
    public List<ArrivalNoticeRow> getArrivalNotice(String arrivalDate) {
        LocalDate date = LocalDate.parse(arrivalDate);
        return shipmentDetailsMapper.selectArrivalNoticeByDateRange(date.toString(), date.plusDays(1).toString());
    }

    @Override
    public List<ArrivalNoticeRow> getMonthlyArrivalNotice(LocalDate arrivalDate) {
        LocalDate monthStart = arrivalDate.withDayOfMonth(1);
        return shipmentDetailsMapper.selectArrivalNoticeByDateRange(
                monthStart.toString(), monthStart.plusMonths(1).toString());
    }

    @Override
    public List<ShipmentDetails> getArrivalQrLabels(LocalDate arrivalDate) {
        return shipmentDetailsMapper.selectArrivalQrLabels(arrivalDate.toString(), arrivalDate.plusDays(1).toString());
    }

    @Override
    public ShipmentDetails getShipmentDetailById(int id) {
        return shipmentDetailsMapper.selectShipmentDetailById(id);
    }
    @Override
    public int countShipmentDetails(Map<String, Object> params) {
        return shipmentDetailsMapper.countShipmentDetails(params);
    }
    @Override
    public List<ShipmentDetails> getAllShipmentDetails(Map<String, Object> params) {
        Integer size = 8, page = 1;
        if (params.containsKey("size")) {
            size = ObjectFormatUtil.toInteger(params.get("size"));
            params.put("size", size);
        }
        if (params.containsKey("page")) {
            page = ObjectFormatUtil.toInteger(params.get("page"));
            params.put("begin", (page - 1) * size);
        }
        return shipmentDetailsMapper.selectAllShipmentDetails(params);    }

    @Override
    public List<ShipmentDetails> getArrivalRecords(Map<String, Object> params) {
        return shipmentDetailsMapper.selectArrivalRecords(params);
    }

    @Override
    public int countArrivalRecords(Map<String, Object> params) {
        return shipmentDetailsMapper.countArrivalRecords(params);
    }

    @Override
    public boolean saveShipmentDetail(ShipmentDetails shipmentDetails) {
        return shipmentDetailsMapper.insertShipmentDetail(shipmentDetails) > 0;
    }
    @Override
    public List<ShipmentDetails> saveAll(List<ShipmentDetails> shipmentDetailsList) {
        if (shipmentDetailsList.isEmpty()) {
            return shipmentDetailsList; // Return the empty list if there's nothing to save
        }
        int count = shipmentDetailsMapper.insertShipmentDetails(shipmentDetailsList);
        if (count == shipmentDetailsList.size()) {
            return shipmentDetailsList;
        } else {
            throw new RuntimeException("Some entities could not be saved"); // Or handle the partial save appropriately
        }
    }
    @Override
    public void updateShipmentDetail(ShipmentDetails shipmentDetails) {
        shipmentDetailsMapper.updateShipmentDetail(shipmentDetails);
    }
    @Override
    public boolean deleteShipmentDetailById(int id) {
        return shipmentDetailsMapper.deleteShipmentDetail(id) > 0;
    }
    @Override
    public boolean batchDeleteShipmentDetails(List<Integer> ids) {
        return shipmentDetailsMapper.batchDeleteShipmentDetails(ids) > 0;
    }
    @Override
    public void updateOperationTypeByUniqueIdentifier(String uniqueIdentifier, String operationType, String placementArea, Date operationTime) throws Exception {
        if ("入库".equals(operationType)) {
            if (!canStockIn(uniqueIdentifier)) {
                throw new Exception("该批次号已入库，不能重复入库");
            }
        }
        List<ShipmentDetails> stockInRecords = shipmentDetailsMapper.findStockInByUniqueIdentifier(uniqueIdentifier);
        if (!stockInRecords.isEmpty()) {
            ShipmentDetails stockInRecord = stockInRecords.get(0);
            // 创建出库记录
            ShipmentDetails stockOutRecord = new ShipmentDetails();
            stockOutRecord.setUniqueIdentifier(stockInRecord.getUniqueIdentifier());
            stockOutRecord.setInvoiceNumber(stockInRecord.getInvoiceNumber());
            stockOutRecord.setCustomer(stockInRecord.getCustomer());
            stockOutRecord.setTradeMode(stockInRecord.getTradeMode());
            stockOutRecord.setDeliveryPoint(stockInRecord.getDeliveryPoint());
            stockOutRecord.setArrivalPortDate(stockInRecord.getArrivalPortDate());
            stockOutRecord.setArrivalDate(stockInRecord.getArrivalDate());
            stockOutRecord.setSteelGrade(stockInRecord.getSteelGrade());
            stockOutRecord.setDimensions(stockInRecord.getDimensions());
            stockOutRecord.setWeight(stockInRecord.getWeight());
            stockOutRecord.setSteelMill(stockInRecord.getSteelMill());
            stockOutRecord.setFurnaceNumber(stockInRecord.getFurnaceNumber());
            stockOutRecord.setInvoiceApplication(stockInRecord.getInvoiceApplication());
            stockOutRecord.setOperationType("入库");
            stockOutRecord.setState("正常");
            stockOutRecord.setSupplierBatchNumber(stockInRecord.getSupplierBatchNumber());
            stockOutRecord.setBundleCount(stockInRecord.getBundleCount());
            stockOutRecord.setPlacementArea(placementArea);
            stockOutRecord.setPurchaser(stockInRecord.getPurchaser());
            stockOutRecord.setTime(operationTime);
            shipmentDetailsMapper.insertShipmentDetail(stockOutRecord);
        }else {
            ShipmentDetails updateRecord = new ShipmentDetails();
            updateRecord.setUniqueIdentifier(uniqueIdentifier);
            updateRecord.setOperationType(operationType);
            updateRecord.setPlacementArea(placementArea);
            updateRecord.setTime(operationTime);
            shipmentDetailsMapper.updateOperationTypeByUniqueIdentifier(updateRecord);
        }
    }

    private boolean canStockIn(String uniqueIdentifier) {
        int netStockInCount = shipmentDetailsMapper.getNetStockInCountByUniqueIdentifier(uniqueIdentifier);
        return netStockInCount <= 0;
    }

    @Override
    public void stockOut(String uniqueIdentifier, Date operationTime) throws Exception {
        int netStockInCount = shipmentDetailsMapper.getNetStockInCountByUniqueIdentifier(uniqueIdentifier);
        if (netStockInCount <= 0) {
            throw new Exception("当前批次号没有可出库的库存");
        }
        // 根据 uniqueIdentifier 和 operationType 为 '入库' 查找记录
        List<ShipmentDetails> stockInRecords = shipmentDetailsMapper.findStockInByUniqueIdentifier(uniqueIdentifier);
        if (stockInRecords != null) {
            ShipmentDetails stockInRecord = stockInRecords.get(0);
            // 创建出库记录
            ShipmentDetails stockOutRecord = new ShipmentDetails();
            stockOutRecord.setUniqueIdentifier(stockInRecord.getUniqueIdentifier());
            stockOutRecord.setInvoiceNumber(stockInRecord.getInvoiceNumber());
            stockOutRecord.setCustomer(stockInRecord.getCustomer());
            stockOutRecord.setTradeMode(stockInRecord.getTradeMode());
            stockOutRecord.setDeliveryPoint(stockInRecord.getDeliveryPoint());
            stockOutRecord.setArrivalPortDate(stockInRecord.getArrivalPortDate());
            stockOutRecord.setArrivalDate(stockInRecord.getArrivalDate());
            stockOutRecord.setSteelGrade(stockInRecord.getSteelGrade());
            stockOutRecord.setDimensions(stockInRecord.getDimensions());
            stockOutRecord.setWeight(stockInRecord.getWeight());
            stockOutRecord.setSteelMill(stockInRecord.getSteelMill());
            stockOutRecord.setFurnaceNumber(stockInRecord.getFurnaceNumber());
            stockOutRecord.setInvoiceApplication(stockInRecord.getInvoiceApplication());
            stockOutRecord.setOperationType("出库");
            stockOutRecord.setSupplierBatchNumber(stockInRecord.getSupplierBatchNumber());
            stockOutRecord.setBundleCount(stockInRecord.getBundleCount());
            stockOutRecord.setPlacementArea(stockInRecord.getPlacementArea());
            stockOutRecord.setPurchaser(stockInRecord.getPurchaser());
            stockOutRecord.setState(stockInRecord.getState());

            stockOutRecord.setTime(operationTime);
            // 插入出库记录
            shipmentDetailsMapper.insertShipmentDetail(stockOutRecord);
        }
    }
    @Override
    public void tuiHuo(String uniqueIdentifier, Date operationTime) throws Exception {
        int netStockInCount = shipmentDetailsMapper.getNetStockInCountByUniqueIdentifier(uniqueIdentifier);
        if (netStockInCount <= 0) {
            throw new Exception("当前批次号没有可退货的库存");
        }
        // 根据 uniqueIdentifier 和 operationType 为 '入库' 查找记录
        List<ShipmentDetails> stockInRecords = shipmentDetailsMapper.findStockInByUniqueIdentifier(uniqueIdentifier);
        if (stockInRecords == null || stockInRecords.isEmpty()) {
            throw new Exception("未找到对应的入库记录，无法退货");
        }

        ShipmentDetails stockInRecord = stockInRecords.get(0);
        // 仅新增一条 operation_type='退货' 流水，不更新原入库记录
        ShipmentDetails returnRecord = new ShipmentDetails();
        returnRecord.setUniqueIdentifier(stockInRecord.getUniqueIdentifier());
        returnRecord.setInvoiceNumber(stockInRecord.getInvoiceNumber());
        returnRecord.setCustomer(stockInRecord.getCustomer());
        returnRecord.setTradeMode(stockInRecord.getTradeMode());
        returnRecord.setDeliveryPoint(stockInRecord.getDeliveryPoint());
        returnRecord.setArrivalPortDate(stockInRecord.getArrivalPortDate());
        returnRecord.setArrivalDate(stockInRecord.getArrivalDate());
        returnRecord.setSteelGrade(stockInRecord.getSteelGrade());
        returnRecord.setDimensions(stockInRecord.getDimensions());
        returnRecord.setWeight(stockInRecord.getWeight());
        returnRecord.setSteelMill(stockInRecord.getSteelMill());
        returnRecord.setFurnaceNumber(stockInRecord.getFurnaceNumber());
        returnRecord.setInvoiceApplication(stockInRecord.getInvoiceApplication());
        returnRecord.setOperationType("退货");
        returnRecord.setSupplierBatchNumber(stockInRecord.getSupplierBatchNumber());
        returnRecord.setBundleCount(stockInRecord.getBundleCount());
        returnRecord.setPlacementArea(stockInRecord.getPlacementArea());
        returnRecord.setPurchaser(stockInRecord.getPurchaser());
        returnRecord.setState(stockInRecord.getState());
        returnRecord.setTime(operationTime);
        shipmentDetailsMapper.insertShipmentDetail(returnRecord);
    }
    @Override
    public String transfer(String uniqueIdentifier, String placementArea) throws Exception {
        // 检查净入库记录数是否大于0
        int netStockInCount = shipmentDetailsMapper.getNetStockInCountByUniqueIdentifier(uniqueIdentifier);
        if (netStockInCount <= 0) {
            throw new Exception("该产品无库存，操作无效");
        }
        List<ShipmentDetails> records = shipmentDetailsMapper.findStockInOrTransferByUniqueIdentifier(uniqueIdentifier);
        if (!records.isEmpty()) {
            ShipmentDetails record = records.get(0);
            // 检查选择的库位是否与原库位相同
            if (placementArea.equals(record.getPlacementArea())) {
                throw new Exception("选择的库位与原库位相同，请选择不同的库位");
            }
            String message = null;  // 用于返回给前端的提示信息
            System.out.println(record.getPlacementArea()+"------>"+placementArea);
            if ((record.getPlacementArea().startsWith("C") || record.getPlacementArea().startsWith("D") || record.getPlacementArea().startsWith("F"))
                    && (placementArea.startsWith("A") || placementArea.startsWith("B") || placementArea.startsWith("E") || placementArea.startsWith("通道"))) {
                // 获取当前年月日作为cutoffDate
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd");
                String cutoffDate = sdf.format(new Date()); // 当前日期

                // 使用record的dimensions, steelGrade, steelMill和cutoffDate进行在库查询
                Map<String, Object> params = new HashMap<>();
                params.put("dimensions", record.getDimensions());
                params.put("steelGrade", record.getSteelGrade());
                params.put("steelMill", record.getSteelMill());
                params.put("cutoffDate", cutoffDate);
                // 调用库存查询服务方法
                List<ShipmentDetails> stockRecords = shipmentDetailsMapper.getStockStatusBeforeCutoffDate(params);

                // 打印查询结果，格式化入库时间
                SimpleDateFormat timeFormat = new SimpleDateFormat("yyyy-MM-dd");
                // 假设最早的入库时间
                Date earliestTime = null;
                ShipmentDetails earliestStockRecord = null;

                for (ShipmentDetails stockRecord : stockRecords) {
                    String formattedTime = timeFormat.format(stockRecord.getTime()); // 格式化入库时间
                    System.out.println("Steel Mill: " + stockRecord.getSteelMill() + ", Steel Grade: " + stockRecord.getSteelGrade()
                            + ", Dimensions: " + stockRecord.getDimensions() + ", Date: " + cutoffDate
                            + ", 区域" + stockRecord.getPlacementArea() + " 入库时间: " + formattedTime);

                    // 判断是否有比当前record的入库时间更早的记录
                    if (earliestTime == null || stockRecord.getTime().before(earliestTime)) {
                        earliestTime = stockRecord.getTime();
                        earliestStockRecord = stockRecord;
                    }
                }
                // 如果找到更早的入库记录，给出提示
                if (earliestStockRecord != null && earliestTime.before(record.getTime())) {
                    String earliestPlacementArea = earliestStockRecord.getPlacementArea();
                    message = "转库成功(FIFO预警：区域" + earliestPlacementArea + " 有更早材料需要优先使用)";
                }
                System.out.println(message);
            }
            ShipmentDetails transferRecord = new ShipmentDetails();
            transferRecord.setUniqueIdentifier(record.getUniqueIdentifier());
            transferRecord.setInvoiceNumber(record.getInvoiceNumber());
            transferRecord.setCustomer(record.getCustomer());
            transferRecord.setTradeMode(record.getTradeMode());
            transferRecord.setDeliveryPoint(record.getDeliveryPoint());
            transferRecord.setArrivalPortDate(record.getArrivalPortDate());
            transferRecord.setArrivalDate(record.getArrivalDate());
            transferRecord.setSteelGrade(record.getSteelGrade());
            transferRecord.setDimensions(record.getDimensions());
            transferRecord.setWeight(record.getWeight());
            transferRecord.setSteelMill(record.getSteelMill());
            transferRecord.setFurnaceNumber(record.getFurnaceNumber());
            transferRecord.setInvoiceApplication(record.getInvoiceApplication());
            transferRecord.setOperationType("转库");
            transferRecord.setSupplierBatchNumber(record.getSupplierBatchNumber());
            transferRecord.setBundleCount(record.getBundleCount());
            transferRecord.setPlacementArea(placementArea);
            transferRecord.setPurchaser(record.getPurchaser());
            transferRecord.setState(record.getState());
            transferRecord.setTime(new Date()); // 设置当前时间
            shipmentDetailsMapper.insertShipmentDetail(transferRecord);
            return message != null ? message : "转库成功";  // 如果有提示信息返回，否则返回“转库成功”
        }
        return "未找到匹配记录";
    }
    public void returnToStock(String uniqueIdentifier, double weight, String placementArea)throws Exception {
        if (!canStockIn(uniqueIdentifier)) {
            throw new Exception("该批次号已在库，不能重复入库");
        }
        List<ShipmentDetails> stockInRecords = shipmentDetailsMapper.findStockInByUniqueIdentifier(uniqueIdentifier);
        if (!stockInRecords.isEmpty()) {
            ShipmentDetails stockInRecord = stockInRecords.get(0);
            // 创建出库记录
            ShipmentDetails stockOutRecord = new ShipmentDetails();
            stockOutRecord.setUniqueIdentifier(stockInRecord.getUniqueIdentifier());
            stockOutRecord.setInvoiceNumber(stockInRecord.getInvoiceNumber());
            stockOutRecord.setCustomer(stockInRecord.getCustomer());
            stockOutRecord.setTradeMode(stockInRecord.getTradeMode());
            stockOutRecord.setDeliveryPoint(stockInRecord.getDeliveryPoint());
            stockOutRecord.setArrivalPortDate(stockInRecord.getArrivalPortDate());
            stockOutRecord.setArrivalDate(stockInRecord.getArrivalDate());
            stockOutRecord.setSteelGrade(stockInRecord.getSteelGrade());
            stockOutRecord.setDimensions(stockInRecord.getDimensions());
            stockOutRecord.setWeight(weight);
            stockOutRecord.setSteelMill(stockInRecord.getSteelMill());
            stockOutRecord.setFurnaceNumber(stockInRecord.getFurnaceNumber());
            stockOutRecord.setInvoiceApplication(stockInRecord.getInvoiceApplication());
            stockOutRecord.setOperationType("返库");
            stockOutRecord.setSupplierBatchNumber(stockInRecord.getSupplierBatchNumber());
            stockOutRecord.setBundleCount(stockInRecord.getBundleCount());
            stockOutRecord.setPlacementArea(placementArea);
            stockOutRecord.setPurchaser(stockInRecord.getPurchaser());
            stockOutRecord.setState(stockInRecord.getState());

            stockOutRecord.setTime(new Date()); // 设置当前时间
            shipmentDetailsMapper.insertShipmentDetail(stockOutRecord);
        }
    }

    @Override
    public List<ShipmentDetails> getStockStatusBeforeCutoffDate(Map<String, Object> params) {
        Integer size = 8, page = 1;
        if (params.containsKey("size")) {
            size = ObjectFormatUtil.toInteger(params.get("size"));
            params.put("size", size);
        }
        if (params.containsKey("page")) {
            page = ObjectFormatUtil.toInteger(params.get("page"));
            params.put("begin", (page - 1) * size);
        }
        return shipmentDetailsMapper.getStockStatusBeforeCutoffDate(params);
    }
    @Override
    public List<Map<String, Object>> viewTransfer(Map<String, Object> params) {
        return shipmentDetailsMapper.viewTransfer(params);
    }

    @Override
    public List<ShipmentDetails> getIntoSDs(Map<String, Object> params) {
        return shipmentDetailsMapper.getIntoSDs(params);
    }
    public double getWeightByUniqueIdentifier(String uniqueIdentifier) {
        return shipmentDetailsMapper.getWeightByUniqueIdentifier(uniqueIdentifier);
    }

    @Override
    public ShipmentDetails getLastCustomer(String steelMill, String steelGrade, String dimensions, String tradeMode) {
        return shipmentDetailsMapper.getLastCustomer(steelMill, steelGrade, dimensions, tradeMode);
    }

    @Override
    public List<Map<String, Object>> getclstatus(Date cutoffDate) {
        return shipmentDetailsMapper.getclstatus(cutoffDate);
    }

    @Override
    public List<Map<String, Object>> getClstatusByDimensions(Date cutoffDate) {
        return shipmentDetailsMapper.getClstatusByDimensions(cutoffDate);
    }
    @Override
    public List<Map<String, Object>> getPipeByDimensions(Date cutoffDate) {
        return shipmentDetailsMapper.getPipeByDimensions(cutoffDate);
    }

    @Override
    public List<Map<String, Object>> getForgByDimensions(Date cutoffDate) {
        return shipmentDetailsMapper.getForgByDimensions(cutoffDate);
    }

    @Override
    public List<Map<String, Object>> getMonthlyInOutWeightByYear(int year) {
        return shipmentDetailsMapper.getMonthlyInOutWeightByYear(year);
    }

    @Override
    public List<Map<String, Object>> getMonthlyCumulativeInventoryStatusByYear(int year) {
        return shipmentDetailsMapper.getMonthlyCumulativeInventoryStatusByYear(year);
    }

    @Override
    public List<Map<String, Object>> queryShipmentDetails(Map<String, Object> params) {
        return shipmentDetailsMapper.queryShipmentDetails(params);
    }
    @Override
    public void updateInvoiceApplication(
            String arrival_date,
            String steel_mill,
            String steel_grade,
            String dimensions,
            String trade_mode,
            String customer,
            String invoice_application,
            BigDecimal original_unit_price,
            BigDecimal new_unit_price,
            boolean mergeCustomers,
            String original_invoice_application) {

        shipmentDetailsMapper.updateInvoiceApplication(
                arrival_date,
                steel_mill,
                steel_grade,
                dimensions,
                trade_mode,
                customer,
                invoice_application,
                original_unit_price,
                new_unit_price,
                mergeCustomers,
                original_invoice_application);
    }

    @Override
    public List<Map<String, Object>> selectInvoiceApplication(Map<String, Object> params) {
        return shipmentDetailsMapper.selectInvoiceApplication(params);
    }

    @Override
    public void updateUnitPrice(String uniqueIdentifier, double unitPrice) {
        shipmentDetailsMapper.updateUnitPrice(uniqueIdentifier, unitPrice);
    }

    @Override
    public List<Map<String, Object>> fetchShipmentDetails(Map<String, Object> params) {
        return shipmentDetailsMapper.getShipmentDetails(params);
    }
    @Override
    public List<Map<String, Object>> getMonthlyInventory(String state, String year) {
        return shipmentDetailsMapper.selectMonthlyInventory(state, year);
    }
}

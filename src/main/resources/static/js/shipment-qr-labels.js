function formatDate(dateStr) {
    if (!dateStr) return '';
    const date = new Date(dateStr);
    const year = date.getFullYear();
    const month = String(date.getMonth() + 1).padStart(2, '0');
    const day = String(date.getDate()).padStart(2, '0');
    return `${year}-${month}-${day}`;
}

function generateQRCode(shipments, selectedArrivalDate) {
    const labels = document.createDocumentFragment();
    const escapeLabelValue = value => $('<span>').text(String(value)).html();

    shipments.forEach((shipment, index) => {
        const arrivalDate = selectedArrivalDate || formatDate(shipment.arrivalDate);
        const containerDiv = document.createElement('div');
        containerDiv.className = 'container';
        containerDiv.style.display = 'flex';
        containerDiv.style.flexDirection = 'column';
        containerDiv.style.alignItems = 'center';
        containerDiv.style.marginBottom = '10px';
        const qrDiv = document.createElement('div');
        const textDiv = document.createElement('div');
        textDiv.style.marginLeft = '5px';
        textDiv.style.fontSize = '13px';
        textDiv.innerHTML = `
            <strong>日期:</strong> ${escapeLabelValue(arrivalDate)}<strong><span> </span>重量:</strong> ${escapeLabelValue(shipment.weight)}<span>kg</span><br>
            <strong>钢厂:</strong> ${escapeLabelValue(shipment.steelMill)}<strong><span> </span>材料ID:</strong> ${escapeLabelValue(shipment.uniqueIdentifier)}<br>
            <strong>钢等:</strong> ${escapeLabelValue(shipment.steelGrade)}<strong>购买方:</strong> ${escapeLabelValue(shipment.purchaser)}<br>
            <strong>炉号:</strong> ${escapeLabelValue(shipment.furnaceNumber)}<br>
            <strong>尺寸:</strong> ${escapeLabelValue(shipment.dimensions)}<br>
            <strong>钢厂生产批号:</strong> ${escapeLabelValue(shipment.supplierBatchNumber)}<br>
            <strong>贸易方式:</strong> ${escapeLabelValue(shipment.tradeMode)}
        `;
        $(qrDiv).qrcode({
            text: [
                arrivalDate, shipment.steelMill, shipment.steelGrade, shipment.furnaceNumber,
                shipment.weight, shipment.bundleCount, shipment.purchaser, shipment.tradeMode,
                shipment.customer, shipment.deliveryPoint, shipment.supplierBatchNumber, shipment.uniqueIdentifier
            ].join('|'),
            width: 140,
            height: 140,
            correctLevel: 3
        });
        containerDiv.append(qrDiv, textDiv);
        labels.appendChild(containerDiv);

        if (index % 2 === 0) {
            const spacerDiv = document.createElement('div');
            spacerDiv.style.height = '340px';
            labels.appendChild(spacerDiv);
        }
    });

    const displayArea = document.getElementById('qrcodeDisplayArea');
    displayArea.textContent = '';
    displayArea.appendChild(labels);
}

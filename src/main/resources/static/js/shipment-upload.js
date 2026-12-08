(function () {
    const fieldNames = [
        'invoiceNumber', 'customer', 'tradeMode', 'deliveryPoint', 'purchaser',
        'arrivalPortDate', 'arrivalDate', 'steelGrade', 'steelType', 'steelSize'
    ];
    let attempt;
    let uploading = false;

    window.submitShipmentUpload = async function (url, displayData, generateQRCode) {
        if (uploading) return;

        const fileInput = document.getElementById('excelFile');
        const file = fileInput.files[0];
        if (!file) {
            layer.alert('请选择导入文件！');
            return;
        }

        const values = fieldNames.map(name => document.getElementById(name).value);
        const formState = JSON.stringify(values);
        if (!attempt || attempt.file !== file || attempt.formState !== formState) {
            const random = window.crypto.getRandomValues(new Uint8Array(16));
            const key = Array.from(random, byte => byte.toString(16).padStart(2, '0')).join('');
            attempt = {file, formState, key};
        }

        const formData = new FormData();
        formData.append('file', file);
        fieldNames.forEach((name, index) => formData.append(name, values[index]));

        const button = fileInput.form.querySelector('[type="submit"]');
        uploading = true;
        button.disabled = true;
        try {
            const response = await fetch(url, {
                method: 'POST',
                headers: {'Idempotency-Key': attempt.key},
                body: formData
            });
            if (!response.ok) {
                throw new Error('HTTP ' + response.status);
            }
            const rows = await response.json();
            displayData(rows);
            generateQRCode(rows);
            if (fileInput.files[0] === file) fileInput.value = '';
            attempt = undefined;
        } catch (error) {
            layer.alert('导入或二维码生成未完成。请检查文件和网络后重试。');
            console.error(error);
        } finally {
            button.disabled = false;
            uploading = false;
        }
    };
})();

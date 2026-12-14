package org.wiringworkbench.android;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Zero-write USB probe for the ProMark T-1000 investigation: lists descriptors the Android USB stack
 * already holds. It never claims an interface and never calls bulkTransfer/controlTransfer.
 */
final class UsbDiagnostics {
    private UsbDiagnostics() {}

    static final String ACTION_PERMISSION = "org.wiringworkbench.android.USB_PERMISSION";

    static final class Endpoint {
        int address, direction, type, maxPacket, interval;
    }
    static final class Iface {
        int id, alternate, cls, subclass, protocol;
        final List<Endpoint> endpoints = new ArrayList<>();
    }
    static final class Device {
        String path = "", manufacturer = "", product = "", serial = "", version = "", error = "";
        int vendorId, productId, cls, subclass, protocol, configurations;
        boolean permission;
        byte[] raw;
        final List<Iface> interfaces = new ArrayList<>();
        boolean printerClass() { for (Iface i : interfaces) if (i.cls == UsbConstants.USB_CLASS_PRINTER) return true; return false; }
    }

    static boolean hostSupported(Context context) {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST);
    }

    static List<Device> scan(Context context) {
        List<Device> out = new ArrayList<>();
        UsbManager manager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (manager == null) return out;
        for (UsbDevice usb : manager.getDeviceList().values()) {
            Device d = new Device();
            d.path = usb.getDeviceName(); d.vendorId = usb.getVendorId(); d.productId = usb.getProductId();
            d.cls = usb.getDeviceClass(); d.subclass = usb.getDeviceSubclass(); d.protocol = usb.getDeviceProtocol();
            d.configurations = usb.getConfigurationCount();
            d.permission = manager.hasPermission(usb);
            if (d.permission) {
                // Name strings need the user's grant on Android 10+; read-only.
                try {
                    d.manufacturer = nz(usb.getManufacturerName()); d.product = nz(usb.getProductName());
                    d.serial = nz(usb.getSerialNumber()); d.version = nz(usb.getVersion());
                } catch (SecurityException e) { d.error = "Device strings unavailable: " + e.getMessage(); }
                UsbDeviceConnection connection = null;
                try {
                    connection = manager.openDevice(usb);
                    if (connection == null) d.error = "Could not open the device. It is busy or disconnected.";
                    else d.raw = connection.getRawDescriptors();
                } catch (RuntimeException e) {
                    d.error = "Descriptor read error: " + e.getMessage();
                } finally { if (connection != null) connection.close(); }
            }
            for (int i = 0; i < usb.getInterfaceCount(); i++) {
                UsbInterface ui = usb.getInterface(i);
                Iface f = new Iface();
                f.id = ui.getId(); f.alternate = ui.getAlternateSetting(); f.cls = ui.getInterfaceClass();
                f.subclass = ui.getInterfaceSubclass(); f.protocol = ui.getInterfaceProtocol();
                for (int e = 0; e < ui.getEndpointCount(); e++) {
                    UsbEndpoint ue = ui.getEndpoint(e);
                    Endpoint ep = new Endpoint();
                    ep.address = ue.getAddress(); ep.direction = ue.getDirection(); ep.type = ue.getType();
                    ep.maxPacket = ue.getMaxPacketSize(); ep.interval = ue.getInterval();
                    f.endpoints.add(ep);
                }
                d.interfaces.add(f);
            }
            out.add(d);
        }
        return out;
    }

    /** Asks Android for access; the answer arrives as the activity resumes. No data is sent to the device. */
    static boolean requestPermission(Context context, String path) {
        UsbManager manager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
        if (manager == null) return false;
        UsbDevice usb = manager.getDeviceList().get(path);
        if (usb == null) return false;
        if (manager.hasPermission(usb)) return true;
        Intent intent = new Intent(ACTION_PERMISSION).setPackage(context.getPackageName());
        manager.requestPermission(usb, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE));
        return true;
    }

    static String className(int cls) {
        switch (cls) {
            case 0: return "defined by interface";
            case UsbConstants.USB_CLASS_AUDIO: return "Audio";
            case UsbConstants.USB_CLASS_COMM: return "CDC";
            case UsbConstants.USB_CLASS_HID: return "HID";
            case UsbConstants.USB_CLASS_PRINTER: return "Printer";
            case UsbConstants.USB_CLASS_MASS_STORAGE: return "Mass storage";
            case UsbConstants.USB_CLASS_HUB: return "Hub";
            case UsbConstants.USB_CLASS_CDC_DATA: return "CDC data";
            case UsbConstants.USB_CLASS_VENDOR_SPEC: return "Vendor specific";
            default: return "class " + cls;
        }
    }

    static String type(int type) {
        switch (type) {
            case UsbConstants.USB_ENDPOINT_XFER_BULK: return "BULK";
            case UsbConstants.USB_ENDPOINT_XFER_INT: return "INTERRUPT";
            case UsbConstants.USB_ENDPOINT_XFER_ISOC: return "ISOCHRONOUS";
            default: return "CONTROL";
        }
    }

    static String hex4(int v) { return String.format(Locale.ROOT, "0x%04X", v & 0xFFFF); }

    /** Plain-text report; the serial number is hidden unless the operator explicitly shows it. */
    static String report(boolean host, String phone, List<Device> devices, boolean showSerial) {
        StringBuilder b = new StringBuilder();
        b.append("Wiring Workbench · read-only USB diagnostic report\n");
        b.append("Device: ").append(phone).append('\n');
        b.append("USB Host (OTG): ").append(host ? "supported" : "unsupported").append('\n');
        b.append("T-1000 direct printing: ").append(T1000Protocol.VERIFIED ? "enabled for the T-1000 profile" : "disabled pending printer verification").append('\n');
        b.append("Devices: ").append(devices.size()).append("\n");
        int n = 0;
        for (Device d : devices) {
            b.append("\n#").append(++n).append(' ').append(d.path).append('\n');
            b.append("VID:PID ").append(hex4(d.vendorId)).append(':').append(hex4(d.productId)).append('\n');
            b.append("Device class: ").append(className(d.cls)).append(" (").append(d.cls).append('/').append(d.subclass).append('/').append(d.protocol).append(")\n");
            b.append("Configurations: ").append(d.configurations).append('\n');
            b.append("USB permission: ").append(d.permission ? "granted" : "not granted").append('\n');
            if (d.permission) {
                b.append("Manufacturer: ").append(d.manufacturer.isEmpty() ? "—" : d.manufacturer).append('\n');
                b.append("Product: ").append(d.product.isEmpty() ? "—" : d.product).append('\n');
                b.append("Version: ").append(d.version.isEmpty() ? "—" : d.version).append('\n');
                b.append("Serial number: ").append(d.serial.isEmpty() ? "—" : showSerial ? d.serial : "hidden").append('\n');
            }
            if (!d.error.isEmpty()) b.append("Error: ").append(d.error).append('\n');
            for (Iface f : d.interfaces) {
                b.append("  Interface ").append(f.id).append(" alt ").append(f.alternate).append(": ").append(className(f.cls))
                        .append(" (").append(f.cls).append('/').append(f.subclass).append('/').append(f.protocol).append(")\n");
                for (Endpoint e : f.endpoints)
                    b.append("    EP ").append(String.format(Locale.ROOT, "0x%02X", e.address & 0xFF)).append(' ')
                            .append(e.direction == UsbConstants.USB_DIR_IN ? "IN" : "OUT").append(' ').append(type(e.type))
                            .append(" max ").append(e.maxPacket).append(" interval ").append(e.interval).append('\n');
            }
            if (d.printerClass()) b.append("Printer-class interface (7). Verify print readiness on the device.\n");
            if (d.raw != null) b.append("Descriptors (").append(d.raw.length).append(" bytes): ").append(T1000Protocol.hex(d.raw)).append('\n');
        }
        return b.toString();
    }

    static String phone() { return Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"; }

    private static String nz(String s) { return s == null ? "" : s; }
}

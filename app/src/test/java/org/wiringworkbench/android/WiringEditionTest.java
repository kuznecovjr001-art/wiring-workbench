package org.wiringworkbench.android;

import static org.junit.Assert.*;
import android.content.ContentValues;
import android.content.Context;
import android.hardware.usb.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.util.ReflectionHelpers;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34)
public class WiringEditionTest {
    @Test public void openingAConnectorReadsItsRowsOnceIncludingJumpersAcrossSqlBatches() throws Exception {
        Db db=new Db(org.robolectric.RuntimeEnvironment.getApplication());
        StringBuilder text=new StringBuilder("core;from_device;to_device\nJ;X1;X1\n");
        for(int i=0;i<510;i++)text.append("W").append(i).append(";X1;X2\n");
        text.append("Other;X01;K2");
        long cabinet=parse(text.toString()).install(db);
        Map<String,EndpointIndex.Entry> entries=EndpointIndex.build(db.endpointRows(cabinet));
        EndpointIndex.Entry x=entries.get("X1");
        assertEquals(512,x.contacts);
        assertEquals(511,x.wireIds.size());
        List<ContentValues> wires=db.endpointWires(cabinet,x.wireIds);
        assertEquals(511,wires.size());
        assertEquals("J",Db.s(wires.get(0),"core"));
        assertEquals(1,entries.get("X01").wireIds.size());
        assertTrue(db.endpointWires(cabinet+1,x.wireIds).isEmpty());
        db.close();
    }
    private Db db;
    @Before public void open() { db=new Db(RuntimeEnvironment.getApplication()); }
    @After public void close() { db.close(); }
    private ConnectionTable parse(String text) { return ConnectionTable.read(text.getBytes(StandardCharsets.UTF_8),"Стенд"); }
    @Test public void zeroPaddedAddressesKeepIndependentProgress() {
        long cabinet=parse("core;from_device;to_device;done_a\nA;X1;K1;1\nB;X01;K2;0").install(db);
        List<ContentValues> wires=db.wires(cabinet);
        Map<String,EndpointIndex.Entry> points=EndpointIndex.build(wires);
        assertEquals(4,points.size());
        assertEquals(1,points.get("X1").contacts);
        assertEquals(1,points.get("X1").connected);
        assertEquals(0,points.get("X01").connected);
        assertEquals(0,EndpointIndex.ends(wires.get(0),"X01"));
    }

    @Test public void measurementReportCannotInstallAsAConnectionTable() {
        long cabinet=parse("core;from_device;to_device\nA;X1;X2").install(db);
        assertTrue(FieldRecords.saveWire(db,cabinet,db.wires(cabinet).get(0),"1,25","Оставить запас"));
        String report=FieldRecords.csv(db,cabinet,Collections.emptyMap());
        int before=db.rows("cabinets",null,null,null,null).size();
        assertThrows(IllegalArgumentException.class,()->parse(report).install(db));
        assertEquals(before,db.rows("cabinets",null,null,null,null).size());
        assertEquals("1,25",Db.s(db.wires(cabinet).get(0),"measured_m"));
    }
    @Test public void documentPickerKeepsTheOriginalCabinetAndJobAfterRecreation() {
        PendingExports requests=new PendingExports();
        requests.start(MainActivity.EXPORT_FIELD,12,71);
        requests.start(MainActivity.EXPORT_PRINT,14,80);
        android.os.Bundle state=new android.os.Bundle();
        requests.save(state);
        PendingExports recreated=new PendingExports();
        recreated.restore(state);
        assertEquals(12,recreated.take(MainActivity.EXPORT_FIELD).cabinet);
        assertEquals(80,recreated.take(MainActivity.EXPORT_PRINT).job);
        assertNull(recreated.take(MainActivity.EXPORT_PRINT));
        assertEquals(ConnectionOrder.TABLE,ConnectionOrder.stored("old-setting",ConnectionOrder.TABLE));
    }
    @Test public void endpointProgressUsesOnlyItsOwnContacts() {
        try (org.robolectric.android.controller.ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity=controller.get();
            activity.cabinet=parse("core;from_device;from_pin;to_device;to_pin\n"
                    +"ТЕСТ-1;UD.X1;1;UD.X1;2\nТЕСТ-2;UD.X1;3;UD.X2;1").install(activity.db);
            List<ContentValues> wires=activity.db.wires(activity.cabinet);
            activity.db.set("wires",Db.id(wires.get(0)),"done_a",1);
            activity.db.set("wires",Db.id(wires.get(1)),"done_b",1);
            activity.content.removeAllViews();
            EndpointScreen.show(activity);
            assertNotNull(visibleText(activity.content,"UD.X1\nConnected 1 of 3"));
            assertNotNull(visibleText(activity.content,"UD.X2\nConnected 1 of 1"));
            visibleText(activity.content,"Remaining").performClick();
            assertNotNull(visibleText(activity.content,"UD.X1\nConnected 1 of 3"));
            assertNull(visibleText(activity.content,"UD.X2\nConnected 1 of 1"));
        }
    }

    @Test public void upgradeKeepsSourceLengthAndMarksAlongsideFieldMeasurements() {
        Context app=RuntimeEnvironment.getApplication();
        try (android.database.sqlite.SQLiteDatabase legacy=app.openOrCreateDatabase("wiring.db",Context.MODE_PRIVATE,null)) {
            legacy.execSQL("CREATE TABLE cabinets (id INTEGER PRIMARY KEY)");
            legacy.execSQL("CREATE TABLE wires (id INTEGER PRIMARY KEY, length TEXT NOT NULL, done_b INTEGER NOT NULL)");
            legacy.execSQL("INSERT INTO cabinets VALUES (1)");
            legacy.execSQL("INSERT INTO wires VALUES (21, '2', 1)");
            legacy.setVersion(1);
        }
        db.set("wires",21,"measured_m","2,125");
        db.set("wires",21,"field_note","Уточнить наконечник");
        ContentValues wire=db.one("wires",21);
        assertEquals("2",Db.s(wire,"length"));
        assertTrue(Db.b(wire,"done_b"));
        assertEquals("2,125",Db.s(wire,"measured_m"));
        assertEquals("Уточнить наконечник",Db.s(wire,"field_note"));
    }

    @Test public void localRecordsExportWithBothLengthsAndKeepCabinetsSeparate() {
        long cabinet=parse("core;from_device;from_pin;to_device;to_pin;length\nЖ1;X1;1;X2;2;2").install(db);
        long other=parse("core;from_device;to_device\nЖ1;X1;X2").install(db);
        ContentValues wire=db.wires(cabinet).get(0);
        String measurement=FieldRecords.length(" 2.125 ");
        assertEquals("2,125",measurement);
        assertNull(FieldRecords.length("0,000"));
        assertNull(FieldRecords.length("2,1257"));
        assertFalse(FieldRecords.saveWire(db,other,wire,"3","Чужой шкаф"));
        assertTrue(FieldRecords.saveWire(db,cabinet,wire,"2.125","=Проверка; экран"));
        db.setPointNote(cabinet,"X1","Уточнить PE");
        String report=FieldRecords.csv(db,cabinet,db.pointNotes(cabinet));
        assertTrue(report.contains(";Ж1;X1 : 1;X2 : 2;2;m;2,125;\"'=Проверка; экран\""));
        assertTrue(report.contains(";X1;;;;;;;Уточнить PE;"));
        assertFalse(FieldRecords.csv(db,other,db.pointNotes(other)).contains("Уточнить PE"));
        db.setPointNote(cabinet,"X1","");
        assertTrue(db.pointNotes(cabinet).isEmpty());
    }

    @Test public void cabinetConnectorsAndEquipmentConnectorsAreSeparateGroups() {
        ConnectionTable table=parse("core;from_device;to_device\n1;-UD.X083;LA.A01.X10\n2;X2;UD.XT062\n3;LA.A01;JH.K01");
        Map<String,EndpointIndex.Entry> entries=EndpointIndex.build(table.rows);
        int cabinetConnector=entries.get("UD.X083").group;
        int equipmentConnector=entries.get("LA.A01.X10").group;
        int terminal=entries.get("UD.XT062").group;
        int equipment=entries.get("LA.A01").group;
        assertEquals(4,new HashSet<>(Arrays.asList(cabinetConnector,equipmentConnector,terminal,equipment)).size());
        assertEquals(equipmentConnector,entries.get("X2").group);
        assertEquals(equipment,entries.get("JH.K01").group);
        assertEquals(ConnectionOrder.UD_CONNECTOR,cabinetConnector);
        assertEquals(ConnectionOrder.CONNECTOR,equipmentConnector);
        assertEquals(ConnectionOrder.CONNECTOR,ConnectionOrder.group("FB.P01.X10.10_1"));
        assertEquals(ConnectionOrder.TERMINAL,ConnectionOrder.group("-UD.ХТ036"));
        assertEquals(ConnectionOrder.EQUIPMENT,ConnectionOrder.group("FB.P01"));
    }
    @Test public void touchingContactsOpensAndClosesOnlyTheirInlineParameters() {
        try (org.robolectric.android.controller.ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity=controller.get();
            String longCode="Т".repeat(600);
            long panel=parse("core;from_device;from_pin;to_device;to_pin;cable_mark;section;length;termin_a;termin_b;harness;cable;article;note\n"
                    +"ТЕСТ-1;UD.X083;a1;JG.K01;T1;Demo cable EXAMPLE-XL-SHIELDED-01;0.75;0;НШВИ;КГ;Ж-1;К-1;А-1;Заметка\n"
                    +"ТЕСТ-2;JG.K02;T2;UD.X083;a2;"+longCode+";1,5;2;АБ;ВГ;;;;").install(activity.db);
            activity.select(panel);
            activity.openConnections("UD.X083");

            android.view.View first=clickableAncestor(visibleText(activity.content,"a1"));
            android.view.View second=clickableAncestor(visibleText(activity.content,"a2"));
            assertNull(visibleText(first,"Termination: НШВИ"));
            first.performClick();
            String cable="EXAMPLE-XL-SHIELDED-01";
            String brand="Wire type: Demo cable "+cable;
            assertEquals(Arrays.asList("Termination: НШВИ",brand,"Cross-section: 0,75 mm²","Length: 0 m","Harness: Ж-1"),
                    parameterLines(first,"Termination: НШВИ"));
            int width=activity.dp(280);
            android.widget.TextView mark=measuredField(first,width,brand);
            assertTrue("The details must use the card width on a phone",mark.getMeasuredWidth()>=activity.dp(250));
            android.text.Layout layout=mark.getLayout();
            int codeStart=brand.indexOf(cable);
            assertEquals(layout.getLineForOffset(codeStart),layout.getLineForOffset(codeStart+cable.length()-1));
            second.performClick();
            assertNotNull(visibleText(first,"Termination: НШВИ"));
            String longBrand="Wire type: "+longCode;
            assertEquals(Arrays.asList("Termination: ВГ",longBrand,"Cross-section: 1,5 mm²","Length: 2 m","Harness: —"),
                    parameterLines(second,"Termination: ВГ"));
            android.widget.TextView longMark=measuredField(second,width,longBrand);
            android.view.View scroll=(android.view.View)longMark.getParent().getParent();
            assertTrue("Fixture must exceed the phone width",longMark.getPaint().measureText(longCode)>scroll.getWidth());
            assertTrue("Oversized words must remain accessible by horizontal scrolling",scroll.canScrollHorizontally(1));
            android.text.Layout longLayout=longMark.getLayout();
            assertEquals(longLayout.getLineForOffset(longBrand.indexOf(longCode)),longLayout.getLineForOffset(longBrand.length()-1));
            first.performClick();
            assertNull(visibleText(first,"Termination: НШВИ"));
            assertNotNull(visibleText(second,"Termination: ВГ"));
        }
    }

    private static android.widget.TextView measuredField(android.view.View row,int width,String text) {
        row.measure(android.view.View.MeasureSpec.makeMeasureSpec(width,android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0,android.view.View.MeasureSpec.UNSPECIFIED));
        row.layout(0,0,width,row.getMeasuredHeight());
        return (android.widget.TextView)visibleText(row,text);
    }

    private static List<String> parameterLines(android.view.View row,String termination) {
        android.view.View first=visibleText(row,termination);
        assertNotNull("Expected the selected contact's termination",first);
        android.view.ViewGroup fields=(android.view.ViewGroup)first.getParent();
        List<String> lines=new ArrayList<>();
        for (int i=0;i<fields.getChildCount();i++) {
            lines.add(((android.widget.TextView)fields.getChildAt(i)).getText().toString());
        }
        return lines;
    }

    private static android.view.View visibleText(android.view.View view,String text) {
        if (view.getVisibility()!=android.view.View.VISIBLE) return null;
        if (view instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView)view).getText())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup parent=(android.view.ViewGroup)view;
            for (int i=0;i<parent.getChildCount();i++) {
                android.view.View found=visibleText(parent.getChildAt(i),text);
                if (found!=null) return found;
            }
        }
        return null;
    }

    private static android.view.View clickableAncestor(android.view.View view) {
        assertNotNull(view);
        while (!view.isClickable()) view=(android.view.View)view.getParent();
        return view;
    }
    @Test public void importedEndpointsAreGroupedAndCountedFromBothEnds() {
        ConnectionTable table=parse("core;from_device;to_device\n1;-UD.X083:01;UD.X083:02\n2;-UD.X083;UD.XT062\n3;XT1;JH.K01\n4;JH.K01;РЕЗЕРВ\n5;X2;LA.A01.X10");
        java.util.Map<String,EndpointIndex.Entry> index=EndpointIndex.build(table.rows);
        assertEquals(6,index.size());
        assertEquals(3,index.get("UD.X083").contacts);
        assertEquals("-UD.X083",index.get("UD.X083").label);
        assertEquals(EndpointIndex.UD_CONNECTOR,index.get("UD.X083").group);
        assertEquals(EndpointIndex.CONNECTOR,index.get("X2").group);
        assertEquals(EndpointIndex.TERMINAL,index.get("UD.XT062").group);
        assertEquals(EndpointIndex.TERMINAL,index.get("XT1").group);
        assertEquals(EndpointIndex.EQUIPMENT,index.get("JH.K01").group);
        assertEquals(2,index.get("JH.K01").contacts);
        assertEquals(3,EndpointIndex.ends(table.rows.get(0),"UD.X083"));
        assertEquals(2,EndpointIndex.ends(table.rows.get(1),"UD.XT062"));
    }
    @Test public void workingEditionUsesTheOriginalSignalRedInBothThemes() {
        boolean initial=Theme.dark;
        try {
            Theme.palette(true);
            assertEquals(0xFFD52B32,Theme.ACCENT);
            Theme.palette(false);
            assertEquals(0xFFC41E2A,Theme.ACCENT);
        } finally { Theme.palette(initial); }
    }
    @Test public void emptyInstallAndRoundtripPreserveRawEndsMarksAndSource() {
        assertTrue(db.wires(1).isEmpty());
        String csv="core;from_device;from_pin;to_device;to_pin;source_ref;source_key;note\nX01;-XT1;001;+XT2;02;Лист 1;REF-07;<img src=x> & пример";
        ConnectionTable source=parse(csv);
        long id=source.install(db);
        db.set("wires",Db.id(db.wires(id).get(0)),"done_a",1);
        assertEquals(id,source.install(db));
        String html=ConnectionTable.html("Таблица <1>",db.wires(id));
        assertFalse(html.contains("<img src=x>"));
        ConnectionTable copy=parse(html);
        assertEquals("Таблица <1>",copy.name);
        ContentValues row=copy.rows.get(0);
        assertTrue(Db.b(row,"done_a")); assertFalse(Db.b(row,"done_b"));
        for(String[] expected:new String[][]{{"from_point","-XT1"},{"from_pin","001"},{"to_pin","02"},{"note","<img src=x> & пример"},{"source_key","REF-07"},{"source_ref","Лист 1"}})
            assertEquals(expected[1],Db.s(row,expected[0]));
        assertEquals(1,db.wires(copy.install(db)).size());
    }
    @Test public void brokenImportKeepsExistingProgress() {
        long id=parse("core;from_device\nA;X1").install(db);
        try { parse("core;from_device\nB;X1\n;X2").install(db); fail(); } catch(IllegalArgumentException expected) { }
        assertEquals("A",Db.s(db.wires(id).get(0),"core"));
        assertEquals(2,db.rows("cabinets",null,null,null,null).size());
    }
    @Test public void ordinaryHtmlUsesHeadingsAndHandlesMissingEndTags() {
        ContentValues w=parse("<HTML><TABLE><TR><TH>Жила<TH>Откуда<TH>Контакт А<TR><TD>К1<TD>XT1<TD>001</TABLE>").rows.get(0);
        assertEquals("001",Db.s(w,"from_pin"));
    }
    @Test public void manualMixedDraftKeepsTextAcrossSettingsAndCanStartAnotherJob() {
        long id=ManualMarkers.create(db,1,"A\n\nБ\nГ");
        ContentValues settings=new ContentValues();settings.put("template",Printing.T_FULL);settings.put("diameter",3.2);settings.put("material","ПВХ");
        Printing.updateJob(db,id,settings);
        assertTrue(Printing.queue(db,id).ok());
        List<ContentValues> items=Printing.items(db,id);
        assertEquals("Б\nГ",Db.s(items.get(1),"text"));
        assertEquals(1,T1000Job.forJob(Arrays.asList(Db.s(items.get(0),"text"),Db.s(items.get(1),"text")),1,"half",0,"PO-01",3008).size());
        Printing.move(db,id,Printing.SENT);Printing.move(db,id,Printing.CONFIRMED);
        assertTrue(ManualMarkers.create(db,1,"Следующий")>id);
    }
    @Test public void twoJobsReuseAndroidGrantForOneAttachedPrinter() {
        MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();
        UsbManager usb=(UsbManager)activity.getSystemService(Context.USB_SERVICE);
        UsbDevice printer=Shadow.newInstanceOf(UsbDevice.class);
        ReflectionHelpers.setField(printer,"mName","/dev/bus/usb/001/004");
        ReflectionHelpers.setField(printer,"mVendorId",0x09C2); ReflectionHelpers.setField(printer,"mProductId",0x0024);
        Shadows.shadowOf(usb).addOrUpdateUsbDevice(printer,true);
        List<String> used=new ArrayList<>();
        activity.withPrinter(used::add); activity.withPrinter(used::add);
        assertEquals(Arrays.asList(printer.getDeviceName(),printer.getDeviceName()),used);
    }
    @Test public void mixedStripThenAnotherJobFinishOnTheSamePort() {
        java.io.ByteArrayOutputStream sent=new java.io.ByteArrayOutputStream();
        T1000Usb.Port port=new T1000Usb.Port() {
            boolean printing;
            public int write(byte[] bytes,int offset,int count) {
                sent.write(bytes,offset,count); printing=true; return count;
            }
            public byte[] query(byte[] command,int count) {
                byte[] reply=Arrays.copyOf(command,count);
                if (count==10) {
                    reply[7]=(byte)(printing?T1000Protocol.PRINTING:T1000Protocol.STANDBY);
                    printing=false;
                }
                return reply;
            }
        };
        for(List<String> labels:Arrays.asList(Arrays.asList("XT1","XT2\n01","XT3"),Collections.singletonList("NEXT"))) {
            List<byte[]> batches=T1000Job.forJob(labels,2,"half",0,"PO-01",T1000Usb.BATCH_BUDGET);
            assertEquals(1,batches.size());
            int before=sent.size();
            assertTrue(T1000Usb.printBatches(port,batches,new StringBuilder(),ms->{}));
            assertArrayEquals(batches.get(0),Arrays.copyOfRange(sent.toByteArray(),before,sent.size()));
        }
    }
    @Test public void editedWireLabelSurvivesMaterialAndTemplateChanges() throws Exception {
        long cab=parse("core;from_device;to_device\nC;X;Y").install(db);
        long wire=Db.id(db.wires(cab).get(0));
        long job=Printing.createJob(db,cab,Arrays.asList(new Printing.Selection(wire,"A"),new Printing.Selection(wire,"B")),Printing.T_CORE).job;
        long item=Db.id(Printing.items(db,job).get(0));
        Printing.editMarker(db,job,item,"X\nY");
        ContentValues values=new ContentValues();values.put("template",Printing.T_ADDRESS);Printing.updateJob(db,job,values);
        assertEquals("X\nY",Db.s(db.one("print_items",item),"text"));
        assertEquals("Y / X",Db.s(Printing.items(db,job).get(1),"text"));
    }
    @Test public void orderSupportsSourceNaturalAndAlphabeticContacts() {
        List<String> rows=new java.util.ArrayList<>(Arrays.asList("B3","A10","A2",""));
        List<String> source=new java.util.ArrayList<>(rows);
        rows.sort(ConnectionOrder.NUMBER.comparator(source::indexOf,v->v));
        assertEquals(Arrays.asList("A2","A10","B3",""),rows);
        rows.sort(ConnectionOrder.LETTERS.comparator(source::indexOf,v->v));
        assertEquals(Arrays.asList("A10","A2","B3",""),rows);
        rows.sort(ConnectionOrder.TABLE.comparator(source::indexOf,v->v));
        assertEquals(source,rows);
        assertEquals(ConnectionOrder.CONNECTOR,ConnectionOrder.group("LA.A01.X10"));
        assertEquals(ConnectionOrder.TERMINAL,ConnectionOrder.group("UD.ХТ036"));
        assertEquals(ConnectionOrder.EQUIPMENT,ConnectionOrder.group("JH.A03"));
    }
    @Test public void sameDeviceAtTwoPlacesKeepsBothEndsAndNotesSeparate() {
        long id=parse("core;from_device;from_place;to_device;to_place;done_a\nJ;X1;+101;X1;+201;1").install(db);
        ContentValues jumper=db.wires(id).get(0);
        Map<String,EndpointIndex.Entry> entries=EndpointIndex.build(db.endpointRows(id));
        assertEquals(2,entries.size());
        for (EndpointIndex.Entry entry:entries.values()) {
            int side=entry.label.contains("+101") ? 1 : 2;
            assertEquals(1,entry.contacts);
            assertEquals(side,EndpointIndex.ends(jumper,entry.key));
            assertEquals(side==1,entry.complete());
            db.setPointNote(id,entry.key,entry.label);
        }
        EndpointIndex.updateMark(entries,jumper,"done_b",true);
        assertTrue(entries.values().stream().allMatch(EndpointIndex.Entry::complete));
        assertEquals(2,db.pointNotes(id).size());
    }

    @Test public void filterAtAnEndpointLooksAtThatEndOnly() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            long panel=parse("core;from_device;from_pin;to_device;to_pin;done_a\n"
                    +"A;X1;01;X2;11;1\nB;X2;12;X1;02;1").install(a.db);
            a.select(panel);
            a.openConnections("X1");
            a.content.removeAllViews(); a.onlyOpen=true;
            ReflectionHelpers.callInstanceMethod(a,"wires");
            assertNull(visibleText(a.content,"01"));
            assertNotNull(visibleText(a.content,"02"));
        }
    }

    @Test public void malformedEngineeringLengthIsNotReportedAsMetres() {
        long id=parse("core;from_device;length\nЖ1;XT1;0,,8").install(db);
        ContentValues w=db.wires(id).get(0);
        assertTrue(WiresScreen.length(w).contains("0,,8"));
        assertTrue(WiresScreen.length(w).contains("review"));
        db.set("wires",Db.id(w),"field_note","Проверить");
        assertFalse(FieldRecords.csv(db,id,db.pointNotes(id)).contains("0,,8;m;"));
    }

    @Test public void portableCopyKeepsMeasurementsAndPointNotesPrivateWhenSharing() {
        long original=parse("core;from_device;to_device;source_key;done_b;sleeve_done\nA;X1;X2;key-01;1;1").install(db);
        ContentValues wire=db.wires(original).get(0);
        FieldRecords.saveWire(db,original,wire,"2,125","Личная запись <1>");
        db.setPointNote(original,"X1","Осмотр & сверка");
        String html=ConnectionTable.html("Шкаф",db.wires(original));
        assertFalse(html.contains("Личная запись"));
        String saved=ConnectionTable.backup("Шкаф",db.wires(original),db.pointNotes(original));
        long copy=parse(saved).install(db);
        assertNotEquals(original,copy);
        ContentValues w=db.wires(copy).get(0);
        assertEquals("2,125",Db.s(w,"measured_m"));
        assertEquals("Личная запись <1>",Db.s(w,"field_note"));
        assertEquals("Осмотр & сверка",db.pointNotes(copy).get("X1"));
        assertEquals("key-01",Db.s(w,"source_key"));
        assertTrue(Db.b(w,"done_b") && Db.b(w,"sleeve_done"));
        assertFalse(Db.b(w,"done_a"));
    }
    @Test public void inFlightMarkersCannotBeConfirmedOnAReopenedJob() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            a.printJob=ManualMarkers.create(a.db,a.cabinet,"A1");
            a.db.set("print_jobs",a.printJob,"status",Printing.SENT);
            a.content.removeAllViews();
            PrintScreen.renderJob(a);
            String label="Confirm printed";
            assertNotNull(visibleText(a.content,label));
            ReflectionHelpers.setStaticField(UsbScreen.class,"busy",true);
            try {
                ReflectionHelpers.setStaticField(UsbScreen.class,"printing",a.printJob);
                a.content.removeAllViews();
                PrintScreen.renderJob(a);
                assertNull(visibleText(a.content,label));
                assertEquals(Printing.SENT,Db.s(a.db.one("print_jobs",a.printJob),"status"));
            } finally {
                ReflectionHelpers.setStaticField(UsbScreen.class,"busy",false);
                ReflectionHelpers.setStaticField(UsbScreen.class,"printing",-1L);
            }
        }
    }

    @Test public void previousDatabaseKeepsNotesMarksAndLengths() {
        Context app=RuntimeEnvironment.getApplication();
        try (var legacy=app.openOrCreateDatabase("wiring.db",Context.MODE_PRIVATE,null)) {
            legacy.execSQL("CREATE TABLE cabinets (id INTEGER PRIMARY KEY)");
            legacy.execSQL("CREATE TABLE wires (id INTEGER PRIMARY KEY, cabinet_id INTEGER, length TEXT, done_a INTEGER, measured_m TEXT, field_note TEXT)");
            legacy.execSQL("CREATE TABLE endpoint_notes (cabinet_id INTEGER,point TEXT,note TEXT)");
            legacy.execSQL("INSERT INTO cabinets VALUES (1)");
            legacy.execSQL("INSERT INTO wires VALUES (4,1,'0',1,'2,125','Текст')");
            legacy.execSQL("INSERT INTO endpoint_notes VALUES (1,'X2','Замечание')");
            legacy.setVersion(2);
        }
        ContentValues row=db.wires(1).get(0);
        assertEquals(5,db.getReadableDatabase().getVersion());
        assertTrue(Db.b(row,"done_a"));
        assertEquals("2,125",Db.s(row,"measured_m"));
        assertEquals("Текст",Db.s(row,"field_note"));
        assertEquals("0",Db.s(row,"length"));
        assertEquals("Замечание",db.pointNotes(1).get("X2"));
    }
    @Test public void copiedEmptyPreviousLengthRetainsTheOriginalZero() {
        ContentValues raw=parse("core;from_device;length\nЖ1;X1;0").rows.get(0);
        raw.put("raw_length","0"); raw.put("length","");
        String saved=ConnectionTable.html("Стенд",Collections.singletonList(raw));
        ContentValues w=db.wires(parse(saved).install(db)).get(0);
        assertEquals("0",Db.s(w,"raw_length"));
        assertEquals("0",Db.s(db.one("wires",Db.id(w)),"length"));
        assertEquals("",Db.s(w,"length"));
    }

    @Test public void longNotesAndAmbiguousPlaceNamesSurviveRestore() {
        long id=parse("core;from_device;from_place;to_device;to_place\nJ;X1;;X1;место не указано").install(db);
        Map<String,EndpointIndex.Entry> points=EndpointIndex.build(db.endpointRows(id));
        assertEquals(2,points.size());
        String longNote="А".repeat(4097);
        for (String point:points.keySet()) db.setPointNote(id,point,longNote);
        db.setPointNote(id,"X1","Общее замечание из 1.17");
        db.set("wires",Db.id(db.wires(id).get(0)),"field_note",longNote);
        long restored=parse(ConnectionTable.backup("Стенд",db.wires(id),db.pointNotes(id))).install(db);
        assertEquals(db.pointNotes(id),db.pointNotes(restored));
        assertEquals(longNote,Db.s(db.wires(restored).get(0),"field_note"));
    }

    @Test public void oversizedEscapedCopyFailsBeforeWritingAnUnusableFile() {
        ContentValues wire=parse("core;from_device;note\nA;X1;"+"&".repeat(4000)).rows.get(0);
        try {
            ConnectionTable.backup("Стенд",Collections.nCopies(450,wire),Collections.emptyMap());
            fail("The importer cannot open a copy over 8 MiB");
        } catch (IllegalArgumentException ex) { assertTrue(ex.getMessage().contains("8 MB")); }
    }
    private static void collectDraftFields(android.view.View view, List<android.widget.EditText> fields) {
        if (view instanceof android.widget.EditText) fields.add((android.widget.EditText)view);
        if (view instanceof android.view.ViewGroup group)
            for (int i=0;i<group.getChildCount();i++) collectDraftFields(group.getChildAt(i),fields);
    }

    @Test public void printParametersSurviveAndroidViewRestorationWithoutWritingTheDraft() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            a.printJob=ManualMarkers.create(a.db,a.cabinet,"Номер");
            a.content.removeAllViews();
            PrintScreen.renderJob(a);
            List<android.widget.EditText> fields=new ArrayList<>();
            collectDraftFields(a.content,fields);
            assertEquals(3,fields.size());
            fields.get(0).setText("3.2");
            fields.get(1).setText("27");
            fields.get(2).setText("5");
            android.util.SparseArray<android.os.Parcelable> saved=new android.util.SparseArray<>();
            a.content.saveHierarchyState(saved);
            a.content.removeAllViews();
            PrintScreen.renderJob(a);
            a.content.restoreHierarchyState(saved);
            fields.clear();
            collectDraftFields(a.content,fields);
            assertEquals("3.2",MainActivity.str(fields.get(0)));
            assertEquals("27",MainActivity.str(fields.get(1)));
            assertEquals("5",MainActivity.str(fields.get(2)));
            assertEquals(1,a.db.one("print_jobs",a.printJob).getAsInteger("copies").intValue());
        }
    }

    @Test public void rotationRestoresPaginationAndExpandedContactWithoutChangingMarks() {
        try (var controller=Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a=controller.get();
            a.wireShow=3*MainActivity.CONNECTION_PAGE;
            a.expandedConnections.add(101L);
            a.location="X1";
            a.onlyOpen=true;
            a.wireSearch="Ж1";
            controller.recreate();
            MainActivity restored=controller.get();
            assertEquals(3*MainActivity.CONNECTION_PAGE,restored.wireShow);
            assertTrue(restored.expandedConnections.contains(101L));
            assertTrue(restored.onlyOpen);
            assertEquals("X1",restored.location);
            assertEquals("Ж1",restored.wireSearch);
        }
    }
}

/* SPDX-FileCopyrightText: 2011-2026 Matúš Sulír, Peter Jakubčo
   SPDX-License-Identifier: GPL-3.0-or-later */
package net.emustudio.edigen.generation;

import net.emustudio.emulib.plugin.cpu.DecodedInstruction;
import net.emustudio.emulib.plugin.cpu.Decoder;
import net.emustudio.emulib.plugin.cpu.InvalidInstructionException;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import static net.emustudio.emulib.number.Numbers.formatHexDigits;
import static org.junit.Assert.*;

public class GeneratedInstructionSemanticsTest {

    private static final String SPEC =
            "root instruction;\n"
                    + "instruction =\n"
                    + "    \"load\": 0x01 imm8 |\n"
                    + "    \"shift\": 0x02 shift8 |\n"
                    + "    \"wide\": 0x03 imm16 |\n"
                    + "    \"op\": 1111 imm32(32) 0000;\n"
                    + "imm8 = imm8: imm8(8);\n"
                    + "shift8 = shift8: shift8(8);\n"
                    + "imm16 = imm16: imm16(16);\n"
                    + "imm32 = imm32: imm32(32);\n"
                    + "%%\n"
                    + "\"%s %X\" = instruction imm8;\n"
                    + "\"%s %X\" = instruction shift8(shift_left);\n"
                    + "\"%s %X\" = instruction imm16(reverse_bytes);\n"
                    + "\"%s %X\" = instruction imm32;\n";

    private static EdigenTestCompiler.Compiled compiled;

    private FakeByteMemory memory;
    private Decoder decoder;

    @BeforeClass
    public static void compileOnce() throws Exception {
        compiled = EdigenTestCompiler.compile(SPEC);
    }

    @AfterClass
    public static void cleanup() throws Exception {
        if (compiled != null) {
            compiled.close();
        }
    }

    @Before
    public void setUp() {
        memory = new FakeByteMemory();
        decoder = compiled.newDecoder(memory);
    }

    @Test
    public void testGeneratedDecoderCapturesStringAndBitSemantics() throws Exception {
        memory.writeBytes(0x100, new byte[]{0x01, (byte) 0xAB});

        DecodedInstruction instruction = decoder.decode(0x100);
        assertEquals(0x100, instruction.getAddress());
        assertEquals(2, instruction.getLength());
        assertEquals("01 AB", formatHexDigits(instruction.getOpcode()));
        assertEquals("load AB", instruction.getText());
    }

    @Test
    public void testKeyWithStringAndBitsSelectsOneRenderingParameter() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = \"prefix\": 0xFF instruction | operand: operand[0x80](8);\n"
                + "%%\n"
                + "\"%X\" = instruction;\n";

        try (EdigenTestCompiler.Compiled mixed = EdigenTestCompiler.compile(spec)) {
            Decoder mixedDecoder = mixed.newDecoder(memory);
            memory.writeBytes(0x100, new byte[]{(byte) 0xFF, (byte) 0x80});

            DecodedInstruction instruction = mixedDecoder.decode(0x100);

            assertEquals(2, instruction.getLength());
            assertEquals("80", instruction.getText());
            assertEquals("FF 80", formatHexDigits(instruction.getOpcode()));
        }
    }

    @Test
    public void testGeneratedRenderingAppliesStrategies() throws Exception {
        memory.writeBytes(0x200, new byte[]{0x02, (byte) 0x81});

        assertEquals("shift 2", decoder.decode(0x200).getText());
    }

    @Test
    public void testEachFormatValueAppliesOnlyItsOwnStrategies() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = \"pair\": 0x04 imm16(16) disp(8);\n"
                + "%%\n"
                + "\"%s %X %X\" = instruction imm16(reverse_bytes) disp(shift_left);\n";

        try (EdigenTestCompiler.Compiled pair = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x04, 0x34, (byte) 0x92, 0x41});

            assertEquals("pair 9234 82", pair.newDecoder(memory).decode(0x100).getText());
        }
    }

    @Test
    public void testSubruleWithoutReturnedValueKeepsFormatReachable() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = \"add %X\": 0000 ignored(1) imm(3);\n"
                + "ignored = 0 | 1;\n"
                + "%%\n"
                + "\"%s\" = instruction imm;\n";

        try (EdigenTestCompiler.Compiled add = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x0D});

            assertEquals("add 5", add.newDecoder(memory).decode(0x100).getText());
        }
    }

    @Test
    public void testImplicitSubruleAcceptsEachOfItsPrePatterns() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = \"plus %X\": 0x01 value[0](8) | \"minus %X\": 0x02 value[1](8);\n"
                + "%%\n"
                + "\"%s\" = instruction value;\n";

        try (EdigenTestCompiler.Compiled signed = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x01, 0x05});
            memory.writeBytes(0x200, new byte[]{0x02, (byte) 0x85});
            Decoder signedDecoder = signed.newDecoder(memory);

            assertEquals("plus 5", signedDecoder.decode(0x100).getText());
            assertEquals("minus 85", signedDecoder.decode(0x200).getText());
        }
    }

    @Test
    public void testSubruleTakesLeadingConstantsOfItsRule() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = prefix(8) instruction | \"nop\": 0x90 | \"mov %X\": 0x88 imm(8);\n"
                + "prefix = \"es: \": 0x26 | \"lock \": 0xF0;\n"
                + "%%\n"
                + "\"%s%s\" = prefix instruction;\n"
                + "\"%s%s\" = prefix instruction imm;\n"
                + "\"%s\" = instruction;\n"
                + "\"%s\" = instruction imm;\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x26, (byte) 0x90});
            memory.writeBytes(0x200, new byte[]{(byte) 0xF0, 0x26, (byte) 0x88, 0x12});
            memory.writeBytes(0x300, new byte[]{0x27});
            Decoder prefixDecoder = compiled.newDecoder(memory);

            assertEquals("es: nop", prefixDecoder.decode(0x100).getText());
            DecodedInstruction mov = prefixDecoder.decode(0x200);
            assertEquals(4, mov.getLength());
            assertEquals("es: mov 12", mov.getText());
            InvalidInstructionException e = assertThrows(InvalidInstructionException.class,
                    () -> prefixDecoder.decode(0x300));
            assertEquals("Unknown instruction 27 00", e.getMessage());
        }
    }

    @Test
    public void testOptionalFormatValueIsEmptyWhenNotDecoded() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = prefix(8) instruction | \"nop\": 0x90 | \"mov %X\": 0x88 imm(8);\n"
                + "prefix = \"es: \": 0x26 | \"lock \": 0xF0;\n"
                + "%%\n"
                + "\"%s%s\" = [prefix] instruction;\n"
                + "\"%s%s\" = [prefix] instruction imm;\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{(byte) 0x90});
            memory.writeBytes(0x200, new byte[]{0x26, (byte) 0x90});
            memory.writeBytes(0x300, new byte[]{(byte) 0x88, 0x12});
            memory.writeBytes(0x400, new byte[]{(byte) 0xF0, 0x26, (byte) 0x88, 0x12});
            Decoder optionalDecoder = compiled.newDecoder(memory);

            assertEquals("nop", optionalDecoder.decode(0x100).getText());
            assertEquals("es: nop", optionalDecoder.decode(0x200).getText());
            assertEquals("mov 12", optionalDecoder.decode(0x300).getText());
            assertEquals("es: mov 12", optionalDecoder.decode(0x400).getText());
        }
    }

    @Test
    public void testOptionalValueBeyondDecodedKeysIsEmpty() throws Exception {
        // prefix gets rule code 10, beyond the decoder's initial key capacity
        String spec = "root instruction;\n"
                + "instruction = prefix(8) instruction | \"nop\": 0x90 | \"mov %s\": 0x88 r1(8);\n"
                + "r1, r2, r3, r4, r5, r6, r7, r8 = \"AL\": 0x00 | \"CL\": 0x01;\n"
                + "prefix = \"es: \": 0x26;\n"
                + "%%\n"
                + "\"%s%s\" = [prefix] instruction;\n"
                + "\"%s%s\" = [prefix] instruction r1;\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{(byte) 0x90});
            memory.writeBytes(0x200, new byte[]{0x26, (byte) 0x88, 0x01});
            Decoder optionalDecoder = compiled.newDecoder(memory);

            assertEquals("nop", optionalDecoder.decode(0x100).getText());
            assertEquals("es: mov CL", optionalDecoder.decode(0x200).getText());
        }
    }

    @Test
    public void testPrefixRuleDeclaredAfterInstructionIsSplitFirst() throws Exception {
        String spec = "root instruction;\n"
                + "instruction = prefix(8) instruction | \"nop\": 0x90;\n"
                + "prefix = seg(8) | \"lock \": 0xF0;\n"
                + "seg = \"es: \": 0x26;\n"
                + "%%\n"
                + "\"%s%s%s\" = [prefix] [seg] instruction;\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x26, (byte) 0x90});
            memory.writeBytes(0x200, new byte[]{(byte) 0xF0, (byte) 0x90});
            Decoder prefixDecoder = compiled.newDecoder(memory);

            assertEquals("es: nop", prefixDecoder.decode(0x100).getText());
            assertEquals("lock nop", prefixDecoder.decode(0x200).getText());
        }
    }

    @Test
    public void testFormatWithManyOptionalValuesMatchesWithoutListingCombinations() throws Exception {
        StringBuilder names = new StringBuilder("o1");
        StringBuilder values = new StringBuilder();
        for (int i = 1; i <= 40; i++) {
            names.append(i > 1 ? ", o" + i : "");
            values.append(" [o").append(i).append(']');
        }
        String spec = "root instruction;\n"
                + "instruction = \"x \": 0x01 o1(8) | \"y\": 0x02;\n"
                + names + " = \"o\": 0x0F;\n"
                + "%%\n"
                + "\"%s%s\" = instruction" + values + ";\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x01, 0x0F});
            memory.writeBytes(0x200, new byte[]{0x02});
            Decoder optionalDecoder = compiled.newDecoder(memory);

            assertEquals("x o", optionalDecoder.decode(0x100).getText());
            assertEquals("y", optionalDecoder.decode(0x200).getText());
        }
    }

    @Test
    public void testFormatIsNotReusedForOtherRulesWithEqualHash() throws Exception {
        // the sets of rule codes {1, 2} and {3} have the same hash
        String spec = "root instruction;\n"
                + "instruction = 0x01 a(4) b(4) | 0x02 c(8);\n"
                + "%%\n"
                + "\"pair %X %X\" = a b;\n"
                + "\"single %X\" = c;\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x01, 0x23});
            memory.writeBytes(0x200, new byte[]{0x02, 0x45});
            Decoder formatDecoder = compiled.newDecoder(memory);

            assertEquals("pair 2 3", formatDecoder.decode(0x100).getText());
            assertEquals("single 45", formatDecoder.decode(0x200).getText());
        }
    }

    @Test
    public void testRulesWithSeveralNamesMayReturnNothing() throws Exception {
        String spec = "root instruction;\n"
                + "instruction, alias = 0x01 a(16);\n"
                + "a, b = 0x02 value(8);\n"
                + "%%\n"
                + "\"%X\" = value;\n";

        try (EdigenTestCompiler.Compiled compiled = EdigenTestCompiler.compile(spec)) {
            memory.writeBytes(0x100, new byte[]{0x01, 0x02, 0x45});

            assertEquals("45", compiled.newDecoder(memory).decode(0x100).getText());
        }
    }

    @Test
    public void testDecoderReadsUnalignedThirtyTwoBitOperandAcrossFiveBytes() throws Exception {
        byte[] image = {(byte) 0xF1, 0x23, 0x45, 0x67, (byte) 0x80};
        memory.writeBytes(0x300, image);

        DecodedInstruction instruction = decoder.decode(0x300);
        assertEquals(5, instruction.getLength());
        assertEquals("F1 23 45 67 80", formatHexDigits(instruction.getOpcode()));
        assertEquals("op 12345678", instruction.getText());
    }

    @Test
    public void testRepeatedRenderingDoesNotMutateCapturedOperand() throws Exception {
        memory.writeBytes(0x220, new byte[]{0x03, 0x00, (byte) 0xFF});

        DecodedInstruction instruction = decoder.decode(0x220);
        assertEquals("03 00 FF", formatHexDigits(instruction.getOpcode()));
        assertEquals("wide FF00", instruction.getText());
        assertEquals("wide FF00", decoder.decode(0x220).getText());
        assertEquals("wide FF00", decoder.decode(0x220).getText());
        assertEquals("03 00 FF", formatHexDigits(instruction.getOpcode()));
    }
}

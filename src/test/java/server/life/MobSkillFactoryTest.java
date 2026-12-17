package server.life;

import client.Disease;
import net.opcodes.SendOpcode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockitoAnnotations;
import tools.PacketCreator;
import tools.Pair;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MobSkillFactoryTest {

    @TempDir
    private Path wzPath;

    @BeforeEach
    void setWzPath() {
        MockitoAnnotations.openMocks(this);
        writeTestFileToTempDir();
        System.setProperty("wz-path", "%s/wz".formatted(wzPath.toString()));
    }

    private void writeTestFileToTempDir() {
        try {
            String testFileContents = readTestFileContents();
            writeTempDirFile(testFileContents);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private String readTestFileContents() throws IOException {
        return new String(getClass()
                .getClassLoader()
                .getResourceAsStream("MobSkill-test.img.xml")
                .readAllBytes()
        );
    }

    private void writeTempDirFile(String fileContents) throws IOException {
        Path tempDirDirectory = wzPath.resolve("wz/Skill.wz");
        Files.createDirectories(tempDirDirectory);
        Path tempDirFile = Files.createFile(tempDirDirectory.resolve("MobSkill.img.xml"));
        Files.writeString(tempDirFile, fileContents);
    }

    @Test
    void shouldLoadExistingMobSkill() {
        Optional<MobSkill> possibleSkill = MobSkillFactory.getMobSkill(MobSkillType.ATTACK_UP, 1);

        assertTrue(possibleSkill.isPresent());
        MobSkill mobSkill = possibleSkill.get();
        assertAll("MobSkill",
                () -> assertEquals(115, mobSkill.getX()),
                () -> assertEquals(5, mobSkill.getMpCon()),
                () -> assertEquals(40_000, mobSkill.getCoolTime()),
                () -> assertEquals(30_000, mobSkill.getDuration())
        );
    }

    @Test
    void aHalfPropSkillSucceedsSometimesNotNeverNorAlways() {
        MobSkill seal = MobSkillFactory.getMobSkillOrThrow(MobSkillType.SEAL, 1);

        int hits = 0;
        for (int i = 0; i < 400; i++) {
            if (seal.makeChanceResult()) {
                hits++;
            }
        }

        assertTrue(hits > 100 && hits < 300, "prop 50 hit " + hits + " of 400");
    }

    /** v84 client image, SecondaryStat decode 0x7a5d2b: the mask bit each debuff is tested at (bit 64 + n is the second long's bit n). */
    private static final Map<Disease, Integer> V84_BIT = Map.of(
            Disease.SLOW, 64, Disease.SEDUCE, 71, Disease.ZOMBIFY, 78, Disease.CONFUSE, 83, Disease.STUN, 113,
            Disease.POISON, 114, Disease.SEAL, 115, Disease.DARKNESS, 116, Disease.WEAKEN, 126, Disease.CURSE, 127);

    @Test
    void debuffMasksAreTheBitsTheV84ClientTests() {
        for (Map.Entry<Disease, Integer> e : V84_BIT.entrySet()) {
            assertEquals(e.getValue(), 64 + Long.numberOfTrailingZeros(e.getKey().getValue()), e.getKey().name());
        }
    }

    @Test
    void sealDebuffPacketIsMaskThenShortIntIntThenTail() {
        MobSkill seal = MobSkillFactory.getMobSkillOrThrow(MobSkillType.SEAL, 1);
        byte[] b = PacketCreator.giveDebuff(List.of(new Pair<>(Disease.SEAL, seal.getX())), seal).getBytes();

        ByteBuffer in = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(SendOpcode.GIVE_BUFF.getValue(), in.getShort());
        assertEquals(0L, in.getLong());
        assertEquals(1L << 51, in.getLong());
        assertEquals(seal.getX(), in.getShort());
        assertEquals(120, in.getShort());
        assertEquals(1, in.getShort());
        assertEquals(30_000, in.getInt());
        assertEquals(0, in.getShort());
        assertEquals(900, in.getShort());
        assertEquals(1, in.get());
        assertEquals(0, in.remaining());
    }

    @Test
    void shouldThrowExceptionOnNonExisting() {
        assertThrows(IllegalArgumentException.class, () -> MobSkillFactory.getMobSkillOrThrow(MobSkillType.DEFENSE_UP, 1));
    }

}

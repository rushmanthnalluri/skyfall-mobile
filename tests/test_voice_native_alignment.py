from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from scripts.verify_voice_native_alignment import verify


class VoiceNativeAlignmentTests(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.apk = Path(tmp.name) / "sample.apk"

    def sample(self, member):
        with ZipFile(self.apk, "w") as archive:
            archive.writestr(member, b"fixture")

    def test_bundle_without_native_code(self):
        self.sample("classes.dex")
        verify(self.apk, "")

    def test_requires_bundle_page_alignment_for_64_bit_libraries(self):
        self.sample("lib/arm64-v8a/libfixture.so")
        with self.assertRaisesRegex(ValueError, "bundle"):
            verify(self.apk, "alignment: PAGE_ALIGNMENT_4K")

    @patch("scripts.verify_voice_native_alignment.subprocess.check_output")
    def test_requires_every_elf_load_segment_to_be_aligned(self, readelf):
        self.sample("lib/x86_64/libfixture.so")
        readelf.return_value = "  LOAD 0x000000 0x0000 0x0000 0x10 0x10 R E 0x4000\n"
        verify(self.apk, "alignment: PAGE_ALIGNMENT_16K")
        readelf.return_value += "  LOAD 0x001000 0x1000 0x1000 0x10 0x10 RW 0x1000\n"
        with self.assertRaisesRegex(ValueError, "ELF"):
            verify(self.apk, "alignment: PAGE_ALIGNMENT_16K")

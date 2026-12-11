.SUFFIXES:

ifeq ($(strip $(DEVKITARM)),)
$(error "DEVKITARM is not set. Use the devkitpro/devkitarm container or install devkitPro.")
endif
ifeq ($(strip $(DEVKITPRO)),)
$(error "DEVKITPRO is not set.")
endif

export PATH := $(DEVKITPRO)/tools/bin:$(DEVKITARM)/bin:$(PATH)

TARGET := AndroidHomebrewMirror
NAME   := Android Homebrew Mirror
DESC   := Stream your Android screen to your 3DS
AUTHOR := Milo
SRC    := source
BUILD  := build

CTRULIB  := $(DEVKITPRO)/libctru
PORTLIBS := $(DEVKITPRO)/portlibs/3ds

ARCH    := -march=armv6k -mtune=mpcore -mfloat-abi=hard -mtp=soft
CFLAGS  := -g -Wall -O2 -mword-relocations -ffunction-sections -std=gnu11 $(ARCH) \
           -D__3DS__ -I$(CTRULIB)/include -I$(PORTLIBS)/include
LDFLAGS := -specs=3dsx.specs -g $(ARCH) -Wl,-Map,$(BUILD)/$(TARGET).map \
           -L$(CTRULIB)/lib -L$(PORTLIBS)/lib
LIBS    := -ljpeg -lctru -lm

CC   := arm-none-eabi-gcc
OBJS := $(patsubst $(SRC)/%.c,$(BUILD)/%.o,$(wildcard $(SRC)/*.c))

.PHONY: all clean

all: $(TARGET).3dsx

$(BUILD)/%.o: $(SRC)/%.c
	@mkdir -p $(BUILD)
	$(CC) $(CFLAGS) -MMD -MP -c $< -o $@

$(TARGET).elf: $(OBJS)
	$(CC) $(LDFLAGS) $(OBJS) $(LIBS) -o $@

$(TARGET).smdh: icon.png
	smdhtool --create "$(NAME)" "$(DESC)" "$(AUTHOR)" icon.png $@

$(TARGET).3dsx: $(TARGET).elf $(TARGET).smdh
	3dsxtool $(TARGET).elf $@ --smdh=$(TARGET).smdh

clean:
	rm -rf $(BUILD) $(TARGET).elf $(TARGET).3dsx $(TARGET).smdh

-include $(OBJS:.o=.d)

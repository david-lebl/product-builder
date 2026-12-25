//! Printing methods & ink configuration.

use indexmap::IndexSet;
use mp_shared::{LocalizedString, PrintingMethodId};
use serde::{Deserialize, Serialize};

mp_shared::named_enum! {
    pub enum PrintingProcessType {
        Offset, Digital, Letterpress, ScreenPrint,
        UVCurableInkjet, LatexInkjet, SolventInkjet,
        DTG, Sublimation, HeatTransfer
    }
}

impl PrintingProcessType {
    pub fn is_large_format_inkjet(self) -> bool {
        matches!(
            self,
            PrintingProcessType::UVCurableInkjet
                | PrintingProcessType::LatexInkjet
                | PrintingProcessType::SolventInkjet
        )
    }
}

/// Process ink set of one side. JSON: wrapped (`{"CMYK":{}}`, `{"ExtendedGamut":{"channels":6}}`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ProcessInk {
    None {},
    Grayscale {},
    CMYK {},
    ExtendedGamut { channels: i32 },
}

impl ProcessInk {
    pub fn channel_count(self) -> i32 {
        match self {
            ProcessInk::None {} => 0,
            ProcessInk::Grayscale {} => 1,
            ProcessInk::CMYK {} => 4,
            ProcessInk::ExtendedGamut { channels } => channels,
        }
    }
}

mp_shared::named_enum! {
    pub enum SpecialInk { White, MetallicGold, MetallicSilver, ClearSpotVarnish, Fluorescent }
}

/// Ink channels printed on a single side of a substrate (`4+W/0`, `4+W/4+W`, `4+2PMS/4+0` are all unambiguous).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SideInk {
    pub process: ProcessInk,
    /// Scala default `0`.
    #[serde(default)]
    pub spot_colors: i32,
    /// Scala default `Set.empty`.
    #[serde(default)]
    pub special_inks: IndexSet<SpecialInk>,
}

impl SideInk {
    /// `SideInk(process)` with no spot colours or special inks.
    pub fn new(process: ProcessInk) -> SideInk {
        SideInk {
            process,
            spot_colors: 0,
            special_inks: IndexSet::new(),
        }
    }
    pub fn blank() -> SideInk {
        SideInk::new(ProcessInk::None {})
    }
    pub fn grayscale() -> SideInk {
        SideInk::new(ProcessInk::Grayscale {})
    }
    pub fn cmyk() -> SideInk {
        SideInk::new(ProcessInk::CMYK {})
    }
    pub fn cmyk_white() -> SideInk {
        SideInk {
            special_inks: IndexSet::from([SpecialInk::White]),
            ..SideInk::cmyk()
        }
    }
    pub fn pms(spots: i32) -> SideInk {
        SideInk {
            spot_colors: spots,
            ..SideInk::blank()
        }
    }

    pub fn total_channels(&self) -> i32 {
        self.process.channel_count() + self.spot_colors.max(0) + self.special_inks.len() as i32
    }

    pub fn is_blank(&self) -> bool {
        self.total_channels() == 0
    }

    /// `"4"`, `"4+W"`, `"0+Au+Ag"` (special inks in declaration order).
    pub fn notation(&self) -> String {
        let base = self.process.channel_count() + self.spot_colors.max(0);
        let mut specials: Vec<SpecialInk> = self.special_inks.iter().copied().collect();
        specials.sort();
        if specials.is_empty() {
            base.to_string()
        } else {
            let names: Vec<&str> = specials
                .iter()
                .map(|s| match s {
                    SpecialInk::White => "W",
                    SpecialInk::MetallicGold => "Au",
                    SpecialInk::MetallicSilver => "Ag",
                    SpecialInk::ClearSpotVarnish => "V",
                    SpecialInk::Fluorescent => "Fl",
                })
                .collect();
            format!("{base}+{}", names.join("+"))
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InkConfiguration {
    pub front: SideInk,
    pub back: SideInk,
}

impl InkConfiguration {
    pub fn new(front: SideInk, back: SideInk) -> InkConfiguration {
        InkConfiguration { front, back }
    }
    pub fn unprinted() -> InkConfiguration {
        InkConfiguration::new(SideInk::blank(), SideInk::blank())
    }
    pub fn cmyk4_0() -> InkConfiguration {
        InkConfiguration::new(SideInk::cmyk(), SideInk::blank())
    }
    pub fn cmyk4_4() -> InkConfiguration {
        InkConfiguration::new(SideInk::cmyk(), SideInk::cmyk())
    }
    pub fn cmyk4_1() -> InkConfiguration {
        InkConfiguration::new(SideInk::cmyk(), SideInk::grayscale())
    }
    pub fn cmyk4w_0() -> InkConfiguration {
        InkConfiguration::new(SideInk::cmyk_white(), SideInk::blank())
    }
    pub fn cmyk4w_4w() -> InkConfiguration {
        InkConfiguration::new(SideInk::cmyk_white(), SideInk::cmyk_white())
    }
    pub fn mono1_0() -> InkConfiguration {
        InkConfiguration::new(SideInk::grayscale(), SideInk::blank())
    }
    pub fn mono1_1() -> InkConfiguration {
        InkConfiguration::new(SideInk::grayscale(), SideInk::grayscale())
    }

    /// `"4+W/0"`.
    pub fn notation(&self) -> String {
        format!("{}/{}", self.front.notation(), self.back.notation())
    }
    pub fn is_single_sided(&self) -> bool {
        self.back.is_blank()
    }
    pub fn is_double_sided(&self) -> bool {
        !self.back.is_blank()
    }
    pub fn max_channels_per_side(&self) -> i32 {
        self.front.total_channels().max(self.back.total_channels())
    }
    /// Front special inks, then the back ones not on the front (Scala `front ++ back`).
    pub fn all_special_inks(&self) -> IndexSet<SpecialInk> {
        self.front
            .special_inks
            .iter()
            .chain(self.back.special_inks.iter())
            .copied()
            .collect()
    }
    pub fn uses_process(&self, p: ProcessInk) -> bool {
        self.front.process == p || self.back.process == p
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PrintingMethod {
    pub id: PrintingMethodId,
    pub name: LocalizedString,
    pub process_type: PrintingProcessType,
    pub max_colors_per_side: Option<i32>,
    pub supports_double_sided: bool,
    /// Scala default `Set.empty`.
    #[serde(default)]
    pub supported_special_inks: IndexSet<SpecialInk>,
    pub description: Option<LocalizedString>,
    /// Scala default `true`.
    #[serde(default = "crate::yes")]
    pub enabled: bool,
}

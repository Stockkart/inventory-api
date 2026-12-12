package com.inventory.user.rest.dto.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The signed-in user's seen page tours and checklists after a change (guided-tour R4.2). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SeenGuidesResponse {
  private List<String> seenGuides;
}
